package com.equio.backend.emailintake.domain;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class BankEmailEvidenceTest {
    private final BankEmailEvidence extractor = new BankEmailEvidence();

    @Test
    void separatesOrderFromRenewalTaxAndFuturePrice() {
        var receipt = extractor.extract("""
                Se renovara
                automaticamente el 8 ene 2026. El plan cambiara
                automaticamente a otro por S/ 90.00 por mes.
                Fecha del pedido: 8 dic 2025 5:11:23 pm GMT-5
                Servicio S/ 15.00 por mes
                Total: S/ 15.00 por mes
                (Incluye IVA de S/ 2.29)
                """);
        assertEquals(new BankEmailEvidence.Money(new BigDecimal("15.00"), "PEN"), receipt.debit());
        assertEquals(LocalDateTime.of(2025, 12, 8, 17, 11, 23), receipt.time());
        assertEquals("-05:00", receipt.offset());
    }

    @Test
    void supportsAdjacentAndWrappedFieldsWithoutAssumingDollarCurrency() {
        var receipt = extractor.extract("""
                Transferencia de *$ 10.00*
                Monto transferido *$ 10.00* Tipo de cambio *S/ 3.4000* *Total cobrado al tipo de cambio* *S/ 34.00*
                Operacion realizada *Transferencia a terceros* Fecha y hora *14 de
                febrero de 2025 - 05:04 PM* Enviado a *Destinatario*
                """);
        assertEquals(new BankEmailEvidence.Money(new BigDecimal("34.00"), "PEN"), receipt.debit());
        assertNull(receipt.original());
        assertNull(receipt.exchangeRate());
        assertEquals(LocalDateTime.of(2025, 2, 14, 17, 4), receipt.time());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Total: EUR 12\nTotal: EUR 15",
            "Monto original: $ 10\nTipo de cambio: 3.4\nTotal cobrado: S/ 100",
            "Total cobrado: PEN 10\nUSD 3",
            "Total: $ 12",
            "Next payment: USD 9.90\nBalance: USD 22",
            "Subtotal: PEN 20\nIncluye IGV de PEN 3"
    })
    void refusesAmbiguityOrAuxiliaryValues(String body) {
        assertNull(extractor.extract(body).debit());
    }

    @Test
    void independentReceiptLabelsAndSecondaryDates() {
        var receipt = extractor.extract("""
                Order date: December 13, 2025 10:20 AM
                Delivery date: December 16, 2025
                Due date: January 10, 2026
                Amount paid: EUR 21.50
                VAT included: EUR 2.00
                Next charge: EUR 39.90
                """);
        assertEquals(new BankEmailEvidence.Money(new BigDecimal("21.50"), "EUR"), receipt.debit());
        assertEquals(LocalDateTime.of(2025, 12, 13, 10, 20), receipt.time());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Fecha del pedido: 12/02/2025", "13/02/2025", "Fecha y hora: 30/02/2025"})
    void refusesUnexplainedOrInvalidDates(String extra) {
        assertNull(extractor.extract("Fecha de compra: 11/02/2025 10:24\n" + extra).day());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Empresa *1234 Mercado Local*", "Merchant: Mercado Local*123456789",
            "Establecimiento: Mercado Local terminal: 987654", "Comercio: Mercado Local #12345"})
    void keepsCommercialDescriptorWithoutStructuredIdentifiers(String body) {
        assertEquals("Mercado Local", extractor.extract(body).merchant());
    }

    @ParameterizedTest
    @ValueSource(strings = {"1234 PLIN Persona", "Tienda 123456", "1234 Cuenta de ejemplo",
            "Tienda 0000 0000 0000 0000", "Tienda 1234ABC", "Tienda *123456 Persona"})
    void neverSalvagesUnclearOrSensitiveNames(String descriptor) {
        assertNull(extractor.extract("Empresa: " + descriptor).merchant());
    }
}
