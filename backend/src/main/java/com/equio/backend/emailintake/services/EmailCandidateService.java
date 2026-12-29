package com.equio.backend.emailintake.services;

import com.equio.backend.emailintake.domain.EmailIntakeDecision.ModelUnavailable;
import com.equio.backend.emailintake.domain.EmailIntakeDecision.Outcome;
import com.equio.backend.emailintake.domain.EmailTextTriage;
import com.equio.backend.emailintake.domain.BankEmailEvidence;
import com.equio.backend.emailintake.domain.EmailBody;
import com.equio.backend.emailintake.domain.ExpenseDraft;
import com.equio.backend.emailintake.domain.ExpenseDraft.ReviewReason;
import org.springframework.stereotype.Service;

import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class EmailCandidateService {
    public enum Result { DRAFT_CREATED, DUPLICATE, IGNORED, NEEDS_REVIEW }

    private final EmailTextTriage triage = new EmailTextTriage();
    private final BankEmailEvidence bankEvidence = new BankEmailEvidence();
    private static final Pattern SECURITY = Pattern.compile("\\b(?:codigo de (?:seguridad|verificacion|confirmacion|validacion)|clave (?:dinamica|temporal)|otp|one.time (?:password|code)|verification code|forwarding confirmation|confirmacion de reenvio)\\b");
    private static final Pattern HOLD = Pattern.compile("\\b(?:temporary[ -]?(?:hold|auth(?:orization)?)|pre-?autori[zs]a(?:cion|tion)|retencion temporal)\\b");
    private static final Pattern RETURNED = Pattern.compile(
            "\\b(?:se (?:ha devuelto|devolvio|reembolso) el (?:monto|importe|dinero)|realizamos (?:una devolucion|un reembolso)"
            + "|(?:devolucion|reversion) (?:realizada|procesada|abonada)|reembolso (?:completado|abonado|procesado)"
            + "|refund (?:completed|processed|issued)|was refunded)\\b");
    private static final Pattern NOT_EXPENSE = Pattern.compile(
            "\\b(?:(?:compra|transaccion|operacion) (?:fue )?rechazada"
            + "|se rechazo (?:tu |la )?compra|pago (?:declinado|rechazado)|(?:purchase|transaction|payment) (?:was )?(?:declined|rejected)"
            + "|retiro|pago pendiente|proximo vencimiento|publicidad|newsletter"
            + "|transferencia (?:entre|a) (?:(?:mis|tus) cuentas|cuentas propias)"
            + "|recepcion de (?:yapeo|plin)|recibiste (?:un )?(?:yapeo|plin)|te yapearon)\\b");
    private static final Pattern REFUND = Pattern.compile("\\b(?:devolucion|reembolso|refund|reversion|estorno|anulacion)\\b");
    private static final Pattern PURPOSE = Pattern.compile("\\b(?:transferencia|plin|yape(?:o)?)\\b");
    private static final Pattern FINANCIAL = Pattern.compile("\\b(?:compra|consumo|transaccion|recibo|factura|receipt|purchase|card payment|cargo|debitado|comision|invoice)\\b");
    private static final Pattern CONSUMPTION = Pattern.compile("\\bconsumo (?:(?:con|de) (?:tu |la )?)?tarjeta\\b");
    private static final Pattern COMPLETED_PURCHASE = Pattern.compile(
            "\\b(?:realizaste (?:un consumo|una compra)|(?:tu |la )?compra (?:fue )?(?:aprobada|completada)"
            + "|(?:purchase|payment) (?:was )?(?:approved|completed))\\b");
    private static final Pattern CONDITIONAL_DECLINE = Pattern.compile(
            "\\b(?:(?:si (?:tu |su |la )?(?:compra|transaccion|operacion|pago) (?:fue )?(?:rechazad[ao]|declinad[ao]))"
            + "|(?:if (?:your |the )?(?:purchase|transaction|payment) (?:was )?(?:declined|rejected)))\\b"
            + "(?:(?:, | (?:o|or) )(?:cancelad[ao]|duplicad[ao]|cancelled|canceled|duplicated)\\b){0,2}"
            + "(?:, (?:(?:el )?(?:plazo|tiempo)(?: estimado)? de (?:la )?(?:devolucion|reembolso) (?:sera|es)"
            + "|(?:the )?(?:estimated )?refund (?:time|period) (?:is|will be))\\b)?");
    private static final Pattern BCP_SECURITY_FOOTER = Pattern.compile(
            "(?m)^\\h*el bcp nunca te solicitara datos confidenciales por correo\\b");
    private static final Pattern BCP_OTP_WARNING = Pattern.compile(
            "(?:no compartas tu codigo de validacion otp\\.|codigo de validacion otp o clave token, para resolver supuestos problemas\\b)");
    private final ExpenseDraftService drafts;
    public EmailCandidateService(ExpenseDraftService drafts) {
        this.drafts = drafts;
    }

    public Result processIncoming(long userId, String fingerprint, String subject, String plain, String html) {
        requireIdentity(userId, fingerprint);
        String text = EmailBody.text(plain, html);
        String normalizedSubject = subject == null ? "" : normalize(subject);
        String body = text == null ? "" : normalize(text);
        var footer = BCP_SECURITY_FOOTER.matcher(body);
        if (normalizedSubject.contains("bcp") && footer.find()) {
            // Disregard only the warning itself. A real code before or after it still vetoes the message.
            String warning = body.substring(footer.start()).replaceAll("\\s+", " ");
            body = body.substring(0, footer.start()) + BCP_OTP_WARNING.matcher(warning).replaceFirst("");
        }
        body = body.replace('*', ' ').replaceAll("\\s+", " ");
        String normalized = normalizedSubject + "\n" + body;
        if (SECURITY.matcher(normalized).find()) return Result.IGNORED;
        if (text == null || (subject != null && subject.length() > 512)) return Result.NEEDS_REVIEW;
        String statusBody = withoutConditionalDeclines(body);
        String statusText = normalizedSubject + "\n" + statusBody;
        if (NOT_EXPENSE.matcher(statusText).find() || BankEmailEvidence.pendingBill(statusText)) return Result.IGNORED;
        // A refunded authorization can still carry the original hold in its merchant name.
        boolean returned = RETURNED.matcher(statusText).find();
        if (HOLD.matcher(statusText).find() && !returned) return Result.IGNORED;
        boolean refund = returned || REFUND.matcher(statusText).find();
        boolean purpose = PURPOSE.matcher(normalized).find();
        boolean bankService = BankEmailEvidence.bankServicePayment(statusText);
        if (!refund && !purpose && !bankService && !FINANCIAL.matcher(normalized).find()) return Result.IGNORED;

        // Triage also vetoes preauthorizations. Remove only that historical signal, not other vetoes.
        var result = triage.decide(returned ? HOLD.matcher(normalizedSubject).replaceAll(" ") : subject,
                returned ? HOLD.matcher(statusBody).replaceAll(" ") : statusBody, ignored -> new ModelUnavailable());
        if (result.outcome() == Outcome.IGNORE) return Result.IGNORED;
        var kind = refund || purpose || result.outcome() == Outcome.REFUND_REVIEW
                || result.outcome() == Outcome.CARD_PAYMENT_REVIEW
                ? null : BankEmailEvidence.kind(normalized, normalizedSubject);
        var evidence = bankEvidence.extract(text, kind == ExpenseDraft.EvidenceKind.RECEIPT);
        var debit = evidence.debit();
        if (debit == null && evidence.day() == null) return Result.NEEDS_REVIEW;
        ReviewReason reason;
        if (refund || result.outcome() == Outcome.REFUND_REVIEW) reason = ReviewReason.REFUND;
        else if (result.outcome() == Outcome.CARD_PAYMENT_REVIEW) reason = ReviewReason.CARD_PAYMENT;
        else if (purpose) reason = ReviewReason.PURPOSE_REQUIRED;
        else if (debit == null || evidence.time() == null) reason = ReviewReason.INCOMPLETE;
        else if (result.outcome() != Outcome.EXPENSE_CANDIDATE && !CONSUMPTION.matcher(normalized).find()) {
            reason = ReviewReason.AMBIGUOUS;
        } else {
            // Postal authenticates the delivery, not the bank. Do not treat From as proof.
            reason = ReviewReason.UNVERIFIED_SOURCE;
        }
        var original = evidence.original();
        String merchant = purpose ? null : evidence.merchant();
        if (merchant == null && kind == ExpenseDraft.EvidenceKind.RECEIPT) {
            merchant = BankEmailEvidence.receiptMerchant(text);
        }
        var draft = new ExpenseDraft(UUID.randomUUID(), debit == null ? null : debit.amount(),
                debit == null ? null : debit.currency(), merchant, evidence.time(),
                ExpenseDraft.Status.PENDING, null, evidence.day(), reason, null, 0,
                original == null ? null : original.amount(), original == null ? null : original.currency(),
                evidence.exchangeRate(), evidence.offset(), kind,
                kind == null ? null : evidence.dollarAmountHint());
        return drafts.recordReview(userId, fingerprint, draft) ? Result.DRAFT_CREATED : Result.DUPLICATE;
    }

    private static String withoutConditionalDeclines(String body) {
        var completed = COMPLETED_PURCHASE.matcher(body);
        if (!completed.find()) return body;
        // A completed purchase can include later help for hypothetical rejections.
        // Mask the conditional status and its refund estimate, not a separate, actual refund.
        int end = completed.end();
        return body.substring(0, end) + CONDITIONAL_DECLINE.matcher(body.substring(end)).replaceAll(" ");
    }

    private static String normalize(String text) {
        return java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").toLowerCase(java.util.Locale.ROOT);
    }

    private static void requireIdentity(long userId, String fingerprint) {
        if (userId <= 0 || fingerprint == null || !fingerprint.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Invalid delivery identity");
        }
    }
}
