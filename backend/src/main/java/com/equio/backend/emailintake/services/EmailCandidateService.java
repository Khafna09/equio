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
    private static final Pattern SECURITY = Pattern.compile("\\b(?:codigo (?:de seguridad|de verificacion|de confirmacion)|clave (?:dinamica|temporal)|otp|one.time (?:password|code)|verification code|forwarding confirmation|confirmacion de reenvio)\\b");
    private static final Pattern NOT_EXPENSE = Pattern.compile("\\b(?:temporary (?:hold|auth)|preautorizaci[oó]n|retencion temporal|transaccion rechazada|pago (?:declinado|rechazado)|compra rechazada|retiro (?:de efectivo|en cajero)|retiro|pago pendiente|proximo vencimiento|publicidad|newsletter|transferencia (?:entre|a) (?:mis |tus )?cuentas propias)\\b");
    private static final Pattern REFUND = Pattern.compile("\\b(?:devolucion|reembolso|refund|reversion|estorno|anulacion)\\b");
    private static final Pattern PURPOSE = Pattern.compile("\\b(?:transferencia|plin|yape(?:o)?)\\b");
    private static final Pattern FINANCIAL = Pattern.compile("\\b(?:compra|consumo|transaccion|recibo|factura|receipt|purchase|card payment|cargo|debitado|comision)\\b");
    private static final Pattern CONSUMPTION = Pattern.compile("\\bconsumo (?:(?:con|de) (?:tu |la )?)?tarjeta\\b");
    private static final Pattern BCP_SECURITY_FOOTER = Pattern.compile(
            "(?m)^[ \\t]*el bcp nunca te solicitara datos confidenciales por correo\\b");
    private final ExpenseDraftService drafts;
    public EmailCandidateService(ExpenseDraftService drafts) {
        this.drafts = drafts;
    }

    public Result processIncoming(long userId, String fingerprint, String subject, String plain, String html) {
        requireIdentity(userId, fingerprint);
        String text = EmailBody.text(plain, html);
        String normalizedSubject = subject == null ? "" : normalize(subject);
        if (text != null && CONSUMPTION.matcher(normalizedSubject).find() && normalizedSubject.contains("bcp")) {
            // The bank's standard warning mentions OTPs but is not itself a verification message.
            var lines = text.split("\\R", -1);
            for (int i = 0; i < lines.length; i++) {
                if (BCP_SECURITY_FOOTER.matcher(normalize(lines[i])).find()) {
                    text = String.join("\n", java.util.Arrays.copyOf(lines, i));
                    break;
                }
            }
        }
        String normalized = normalize((subject == null ? "" : subject) + "\n" + (text == null ? "" : text));
        if (SECURITY.matcher(normalized).find()) return Result.IGNORED;
        if (text == null || (subject != null && subject.length() > 512)) return Result.NEEDS_REVIEW;
        if (NOT_EXPENSE.matcher(normalized).find()) return Result.IGNORED;
        boolean refund = REFUND.matcher(normalized).find();
        boolean purpose = PURPOSE.matcher(normalized).find();
        if (!refund && !purpose && !FINANCIAL.matcher(normalized).find()) return Result.IGNORED;

        var result = triage.decide(subject, text, ignored -> new ModelUnavailable());
        if (result.outcome() == Outcome.IGNORE) return Result.IGNORED;
        var evidence = bankEvidence.extract(text);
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
        var draft = new ExpenseDraft(UUID.randomUUID(), debit == null ? null : debit.amount(),
                debit == null ? null : debit.currency(), purpose ? null : evidence.merchant(), evidence.time(),
                ExpenseDraft.Status.PENDING, null, evidence.day(), reason, null, 0,
                original == null ? null : original.amount(), original == null ? null : original.currency(),
                evidence.exchangeRate(), evidence.offset());
        return drafts.recordReview(userId, fingerprint, draft) ? Result.DRAFT_CREATED : Result.DUPLICATE;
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
