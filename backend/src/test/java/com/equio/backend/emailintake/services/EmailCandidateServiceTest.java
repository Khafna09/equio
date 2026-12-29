package com.equio.backend.emailintake.services;

import com.equio.backend.emailintake.domain.ExpenseDraft;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static com.equio.backend.emailintake.domain.ExpenseDraft.ReviewReason.*;
import static com.equio.backend.emailintake.services.EmailCandidateService.Result.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EmailCandidateServiceTest {
    private static final String SERVICE = "Fwd: Constancia de pago de servicio - Banca movil";
    private static final String PAYMENT = """
            Empresa: Servicios
            Servicio: Recibo soles
            Fecha y hora: Jueves, 03 Diciembre 2026 - 01:36 P. M.
            Monto total: S/ 57.20
            Importe: S/ 57.20
            Cargo fijo: S/ 0.00
            Mora: S/ 0.00
            Fecha de vencimiento: 27/11/2026
            """;

    @Test
    void bankConfirmationIsNotASecondMerchantReceipt() {
        var draft = capture(SERVICE, PAYMENT, null);
        assertEquals(UNVERIFIED_SOURCE, draft.reviewReason());
        assertEquals(ExpenseDraft.EvidenceKind.BANK, draft.evidenceKind());
        assertEquals(new BigDecimal("57.20"), draft.amount());
        assertEquals("PEN", draft.currency());
        assertEquals(LocalDateTime.of(2026, 12, 3, 13, 36), draft.occurredAt());
    }

    @Test
    void reconcilesServiceComponentsAcrossHtmlCells() {
        var draft = capture(SERVICE, null, "<table><tr><td>Fecha y hora:</td><td>03/12/2026 - 01:37 p.m.</td></tr>"
                + "<tr><td>Monto total:</td><td>S/ 173.50</td></tr><tr><td>Importe:</td><td>S/ 172</td></tr>"
                + "<tr><td>Cargo fijo:</td><td>S/ 1.50</td></tr></table>");
        assertEquals(new BigDecimal("173.50"), draft.amount());
        assertEquals(LocalDateTime.of(2026, 12, 3, 13, 37), draft.occurredAt());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Mora: USD 0", "Cargo fijo: S/ 1", "Monto total: S/ 60", "Otra compra: S/ 12"})
    void rejectsUnreconciledBreakdowns(String extra) {
        assertNull(capture(SERVICE, PAYMENT + extra, null).amount());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Factura pendiente", "Recibo por pagar", "Invoice unpaid", "Factura con vencimiento", "Bill payment reminder"})
    void pendingBillsAreNotPayments(String title) {
        assertEquals(IGNORED, candidate.processIncoming(1, KEY, title, "Importe: PEN 22\n03/12/2026", null));
        verifyNoInteractions(drafts);
    }

    @Test
    void paidInvoiceIsAReceipt() {
        var draft = capture("Invoice", "Amount paid: USD 22\nPaid on 2026-12-03 12:00 a. m.\nDue date: 2026-12-05", null);
        assertEquals(ExpenseDraft.EvidenceKind.RECEIPT, draft.evidenceKind());
        assertEquals(LocalDateTime.of(2026, 12, 3, 0, 0), draft.occurredAt());
    }

    @Test
    void noonAndOffset() {
        var draft = capture(SERVICE, PAYMENT.replace("01:36 P. M.", "12:36 p. m. GMT-05:00"), null);
        assertEquals(LocalDateTime.of(2026, 12, 3, 12, 36), draft.occurredAt());
        assertEquals("-05:00", draft.originalTimeOffset());
    }

    @Test
    void rejectsInvalidMeridiem() {
        assertNull(capture(SERVICE, PAYMENT.replace("01:36", "13:36"), null).occurredAt());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Se ha devuelto el monto de", "Refund processed", "Devolucion abonada",
            "Reembolso procesado por preautorizacion"})
    void completedRefundWinsOverOriginalHoldDescriptor(String returned) {
        var draft = capture("Aviso", returned + " PEN 4.50\nFecha y hora: 16/10/2025 04:32 PM\nEmpresa: SHOP *TEMPORARY HOLD", null);
        assertEquals(REFUND, draft.reviewReason());
        assertNull(draft.evidenceKind());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Compra aprobada", "Refund policy", "Devolucion pendiente",
            "Refund processed verification code", "Refund processed pago rechazado"})
    void holdAloneOrVetoDoesNotCreateDraft(String subject) {
        assertEquals(IGNORED, candidate.processIncoming(1, KEY, subject,
                "Empresa: SHOP *TEMPORARY HOLD\nImporte: PEN 4.50\n2026-12-04 13:00", null));
        verifyNoInteractions(drafts);
    }

    @Test
    void ignoresCompactAuthorizationDescriptor() {
        assertEquals(IGNORED, candidate.processIncoming(1, KEY, "Consumo tarjeta",
                "Empresa: STORE* TEMPORARYAUTH\nImporte: PEN 3.95\n2025-05-19 14:28", null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Pago programado", "En proceso", "No se completó", "Pago por confirmar"})
    void unresolvedServiceIsNotCompleted(String status) {
        assertEquals(AMBIGUOUS, capture(SERVICE, PAYMENT.replace("Servicio: Recibo soles", status), null).reviewReason());
    }
    private static final String ITEMIZED = """
            ---------- Forwarded message ----------
            From: Example Seller
            Date: Tue, Jan 20, 2026 at 4:45 PM
            Subject: Your receipt
            To: Customer

            Your receipt from Orchard, Inc. #1234-5678
            Receipt from Orchard, Inc.
            $23.60
            Paid on December 14, 2025 with [image: card]

            Dec 14, 2025\u2013Jan 14, 2026

            Service
            $20.00

            Subtotal
            $20.00

            Total excluding tax
            $20.00

            VAT - Peru (18%)
            $3.60

            Total
            $23.60

            Amount paid
            $23.60
            """;

    @Test
    void receiptUsesPaymentDayAndReconciledHintNotPeriodOrForwardTime() {
        var draft = capture("Fwd: Your receipt", ITEMIZED.replace("\n", "\r\n"), null);
        assertEquals(ExpenseDraft.EvidenceKind.RECEIPT, draft.evidenceKind());
        assertEquals("Orchard, Inc.", draft.description());
        assertEquals(LocalDate.of(2025, 12, 14), draft.operationDate());
        assertNull(draft.occurredAt());
        assertNull(draft.amount());
        assertNull(draft.currency());
        assertEquals(new BigDecimal("23.60"), draft.dollarAmountHint());
        assertEquals(INCOMPLETE, draft.reviewReason());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Amount paid: $50", "Total: $50", "Extra: $50", "Amount charged: USD 23.60"})
    void refusesContradictoryReceiptEvidence(String extra) {
        assertNull(capture("Receipt", ITEMIZED + extra, null).dollarAmountHint());
    }

    @Test
    void refusesMismatchedTaxAndConflictingPaymentsOrSecurityCodes() {
        assertNull(capture("Receipt", ITEMIZED.replace("$3.60", "$3.65"), null).dollarAmountHint());
        assertEquals(NEEDS_REVIEW, candidate.processIncoming(1, KEY, "Receipt", ITEMIZED + "Paid on December 15, 2025", null));
        assertEquals(IGNORED, candidate.processIncoming(1, KEY, "Receipt", ITEMIZED + "Verification code: 123456", null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Your receipt from Mercado Azul USD 12.00", "Recibo de Mercado Azul US$ 12,00",
            "Mercado Azul\nCompraste un libro de Editorial Sol en Mercado Azul.",
            "Mercado Azul\nSe renovó tu suscripción a Editorial Sol en Mercado Azul y se realizaron los cargos."})
    void recognizesReceiptHeader(String header) {
        var draft = capture("Receipt", header + "\nTotal: USD 12.00\nOrder date: 2026-01-12", null);
        assertEquals("Mercado Azul", draft.description());
        assertEquals(ExpenseDraft.EvidenceKind.RECEIPT, draft.evidenceKind());
    }

    @Test
    void conflictingSellersAreNotGuessed() {
        var draft = capture("Recibo", "Vendedor: Mercado Azul\nVendedor: Otra Tienda\nTotal: PEN 12", null);
        assertNull(draft.description());
    }
    private static final String KEY = "a".repeat(64);
    private static final String WARNING = """

            El BCP nunca te solicitará datos confidenciales por correo, tales como tu
            clave secreta o número de tarjeta, código CVV,
            código de validación OTP o clave Token, para resolver supuestos problemas
            con tus cuentas.
            """;
    private final ExpenseDraftService drafts = mock(ExpenseDraftService.class);
    private final EmailCandidateService candidate = new EmailCandidateService(drafts);

    private static final String CONSUMPTION_WITH_HELP = """
            Realizaste un consumo de *$ 5.00* con tu tarjeta de crédito.
            Total del consumo *$ 5.00*
            Fecha y hora *15 de diciembre de 2025 - 11:31 AM*
            Empresa *Tienda Ejemplo*

            ¿Problemas con tus compras?
            Si tu compra fue rechazada, cancelada o duplicada, el tiempo estimado de
            devolución será de 3 a 7 días.
            """;

    @Test
    void conditionalDeclineAfterCompletedPurchaseDoesNotHideTheDraft() {
        var result = capture("Consumo con tu tarjeta de crédito", CONSUMPTION_WITH_HELP, null);
        assertEquals("Tienda Ejemplo", result.description());
        assertEquals(LocalDateTime.of(2025, 12, 15, 11, 31), result.occurredAt());
        assertEquals(ExpenseDraft.EvidenceKind.BANK, result.evidenceKind());
        assertEquals(INCOMPLETE, result.reviewReason());
        assertNull(result.amount());
        assertNull(result.currency());
        assertEquals(new BigDecimal("5.00"), result.dollarAmountHint());
    }

    @Test
    void conditionalDeclineHandlingDoesNotDependOnIssuerOrLanguage() {
        var result = capture("Card transaction", """
                Purchase was approved.
                Amount paid: USD 5.00
                Transaction date: December 15, 2025 11:31 AM
                Merchant: Example Shop
                If your purchase was declined or canceled, the estimated refund period is 3 days.
                """, null);
        assertEquals(new BigDecimal("5.00"), result.amount());
        assertEquals("USD", result.currency());
    }

    @Test
    void actualRefundAfterConditionalHelpRemainsARefund() {
        var result = capture("Consumo con tu tarjeta de crédito",
                CONSUMPTION_WITH_HELP + "\nProcesamos el reembolso de esta operación.", null);
        assertEquals(REFUND, result.reviewReason());
        assertNull(result.evidenceKind());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Tu compra fue rechazada.", "Payment was declined.",
            "Código de seguridad: 123456", "OTP: AB12CD", "Confirma tu identidad con el código de validación"})
    void realDeclinesAndSecuritySignalsStillVetoEvenWithAConditionalFooter(String signal) {
        assertEquals(IGNORED, candidate.processIncoming(1, KEY, "Compra", CONSUMPTION_WITH_HELP + "\n" + signal, null));
        verifyNoInteractions(drafts);
    }

    @Test
    void declinedSubjectCannotBeOverriddenByTheBody() {
        assertEquals(IGNORED, candidate.processIncoming(1, KEY, "Tu compra fue rechazada", CONSUMPTION_WITH_HELP, null));
        verifyNoInteractions(drafts);
    }

    @Test
    void conditionalLanguageAloneIsNotEvidenceOfPurchase() {
        assertEquals(IGNORED, candidate.processIncoming(1, KEY, "Ayuda",
                "Si tu compra fue rechazada, comunícate con el comercio. Límite S/ 10.00", null));
        verifyNoInteractions(drafts);
    }

    @Test
    void extractsPeruvianDateAndMerchantWithoutConfusingBalanceOrDeliveryDate() {
        var result = capture("Consumo Tarjeta de Debito", """
                Importe: S/ 42.50
                Saldo disponible: S/ 527.32
                Comercio: Libreria del Centro
                Fecha de operacion: 13 de diciembre de 2025 - 12:09 PM
                Enviado: 14/12/2025 21:31
                """, null);
        assertEquals(new BigDecimal("42.50"), result.amount());
        assertEquals("PEN", result.currency());
        assertEquals("Libreria del Centro", result.description());
        assertEquals(LocalDateTime.of(2025, 12, 13, 12, 9), result.occurredAt());
        assertEquals(UNVERIFIED_SOURCE, result.reviewReason());
    }

    @Test
    void receiptHtmlPreservesDecimalAndDateOnly() {
        var result = capture("Recibo de servicio", null, """
                <table><tr><td>Total pagado:</td><td>US$ 5.00</td></tr>
                <tr><td>Fecha:</td><td>15 de dezembro de 2025</td></tr></table>
                <script>Contraseña: 123456</script>
                """);
        assertEquals(new BigDecimal("5.00"), result.amount());
        assertEquals(LocalDate.of(2025, 12, 15), result.operationDate());
        assertNull(result.occurredAt());
        assertEquals(INCOMPLETE, result.reviewReason());
    }

    @Test
    void separatesOriginalCurrencyFromActualDebitAndNeverInfersPurpose() {
        var result = capture("Transferencia a terceros", """
                Monto original: US$ 64.72
                Tipo de cambio: S/ 3.3990
                Total debitado: S/ 220.00
                Fecha de operacion: 14 de Febrero de 2025 - 05:04 PM
                Comercio: Nombre de destinatario
                """, null);
        assertEquals(new BigDecimal("220.00"), result.amount());
        assertEquals(new BigDecimal("64.72"), result.originalAmount());
        assertEquals("USD", result.originalCurrency());
        assertEquals(PURPOSE_REQUIRED, result.reviewReason());
        assertNull(result.description());
    }

    @Test
    void ignoresSecurityMessagesRejectionsHoldsAndPersonalMail() {
        for (String subject : new String[]{"Tu codigo de verificacion", "Compra rechazada", "Consumo TEMPORARY HOLD",
                "Retiro en cajero", "Newsletter", "Hola"}) {
            assertEquals(IGNORED, candidate.processIncoming(1, KEY, subject, "S/ 9.99", null), subject);
        }
        verifyNoInteractions(drafts);
    }

    @Test
    void ambiguousCurrencyOrConflictingValuesStayIncomplete() {
        var result = capture("Compra aprobada", "Importe: $ 8.20\nFecha: 20 nov 2025 5:24:23 pm GMT-5", null);
        assertEquals(LocalDateTime.of(2025, 11, 20, 17, 24, 23), result.occurredAt());
        assertEquals("-05:00", result.originalTimeOffset());
        assertNull(result.amount());
        assertEquals(INCOMPLETE, result.reviewReason());
    }

    @Test
    void refundsCannotBeConfusedWithNewExpenses() {
        var result = capture("Devolucion", "Importe: S/ 13.50\nFecha: 20/11/2025 11:40", null);
        assertEquals(REFUND, result.reviewReason());
    }

    @Test
    void forwardedRefundWithStandardWarningIsReviewOnly() {
        var result = capture("Fwd: Realizamos una devolución de una operación a tu Tarjeta de Débito BCP", """
                ---------- Forwarded message ---------
                From: Notificaciones <banco@example.test>
                Subject: Realizamos una devolución de una operación a tu Tarjeta de Débito
                BCP - Servicio de Notificaciones BCP
                To: titular@example.test

                Hemos devuelto el monto de *S/ 8.50* a tu cuenta.
                Total devuelto *S/ 8.50*
                Fecha y hora *21 de noviembre de 2025 - 03:04 PM*
                Nombre del Comercio *Tienda Uno*
                """ + WARNING, null);
        assertEquals(REFUND, result.reviewReason());
        assertEquals(ExpenseDraft.Status.PENDING, result.status());
        assertEquals("Tienda Uno", result.description());
        assertEquals(new BigDecimal("8.50"), result.amount());
        assertEquals(LocalDateTime.of(2025, 11, 21, 15, 4), result.occurredAt());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Empresa *Café Central*", "Empresa: Café Central", "Empresa\tCafé Central",
            "Nombre del Comercio *Café Central*", "Comercio: *Café Central*"})
    void extractsOnlyTheLabelledMerchantFromConsumption(String company) {
        var result = capture("Fwd: Realizaste un consumo con tu Tarjeta de Débito BCP",
                "Total del consumo *S/ 21.30*\nFecha y hora *20 de noviembre de 2025 - 09:20 AM*\n"
                        + company + "\nNúmero de operación *123456*" + WARNING, null);
        assertEquals("Café Central", result.description());
        assertEquals(ExpenseDraft.EvidenceKind.BANK, result.evidenceKind());
        assertNull(result.categoryId());
        assertEquals(UNVERIFIED_SOURCE, result.reviewReason());
        assertEquals(new BigDecimal("21.30"), result.amount());
        assertEquals(LocalDateTime.of(2025, 11, 20, 9, 20), result.occurredAt());
    }

    @Test
    void htmlTableMaySplitMerchantAcrossCells() {
        var result = capture("Compra aprobada", null, """
                <table><tr><td>Empresa</td><td>Tienda Uno</td></tr>
                <tr><td>Importe:</td><td>S/ 8.50</td></tr></table>
                """);
        assertEquals("Tienda Uno", result.description());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Empresa *PLIN Persona*", "Empresa *Tienda 123456*", "Empresa *persona@example.test*",
            "Empresa *Tienda Uno*\nComercio: Tienda Dos", "Empresa\nFecha y hora *12:00 PM*",
            "Empresa *Tienda sin cierre", "Empresa no disponible"})
    void skipsSensitiveConflictingOrMissingNames(String company) {
        assertNull(capture("Compra aprobada", "Importe: S/ 8.50\n" + company, null).description());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Transferencia entre mis cuentas", "Recibiste un *yapeo de S/ 8.50*",
            "Constancia de recepción de Yapeo a celular", "Tu compra fue rechazada", "Se rechazó tu compra"})
    void ignoresNonExpensesEvenWithoutSecurityBoilerplate(String status) {
        String body = status + "\nImporte: S/ 8.50\nFecha y hora *20 de noviembre de 2025 - 09:20 AM*";
        for (String suffix : new String[]{"", WARNING}) {
            assertEquals(IGNORED, candidate.processIncoming(1, KEY, "Notificación BCP", body + suffix, null));
        }
        verifyNoInteractions(drafts);
    }

    @Test
    void standardWarningNeverMasksAnActualSecurityNotice() {
        String subject = "Consumo con tu tarjeta BCP";
        String notice = "Importe: S/ 8.50\nCódigo de validación OTP: 123456\n";
        for (String body : new String[]{notice + WARNING, WARNING + notice, WARNING + "Código de seguridad: 123456\nS/ 8.50"}) {
            assertEquals(IGNORED, candidate.processIncoming(1, KEY, subject, body, null));
        }
        verifyNoInteractions(drafts);
    }

    @Test
    void manualForwardUsesOperationTimeInsteadOfQuotedHeaderOrUserComment() {
        var result = capture("Fwd: Realizaste un consumo con tu Tarjeta de Debito BCP", """
                Mi comentario: S/ 55.00
                ---------- Forwarded message ---------
                From: Banco de ejemplo <aviso@example.test>
                Date: 20/11/2025 14:40
                Subject: Compra aprobada con tarjeta - Servicio de notificaciones
                del banco de ejemplo
                To: titular@example.test

                Importe: S/ 13.50
                Fecha de operacion: 20/11/2025 11:40

                El BCP nunca te solicitara datos confidenciales por correo.
                No compartas tu codigo de validacion OTP.
                """, null);
        assertEquals(new BigDecimal("13.50"), result.amount());
        assertEquals(LocalDateTime.of(2025, 11, 20, 11, 40), result.occurredAt());
    }

    private ExpenseDraft capture(String subject, String body, String html) {
        when(drafts.recordReview(eq(1L), eq(KEY), any())).thenReturn(true);
        assertEquals(DRAFT_CREATED, candidate.processIncoming(1, KEY, subject, body, html));
        var argument = ArgumentCaptor.forClass(ExpenseDraft.class);
        verify(drafts).recordReview(eq(1L), eq(KEY), argument.capture());
        return argument.getValue();
    }
}
