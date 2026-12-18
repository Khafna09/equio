package com.equio.backend.emailintake.services;

import com.equio.backend.emailintake.domain.ExpenseDraft;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static com.equio.backend.emailintake.domain.ExpenseDraft.ReviewReason.*;
import static com.equio.backend.emailintake.services.EmailCandidateService.Result.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EmailCandidateServiceTest {
    private static final String KEY = "a".repeat(64);
    private final ExpenseDraftService drafts = mock(ExpenseDraftService.class);
    private final EmailCandidateService candidate = new EmailCandidateService(drafts);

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
