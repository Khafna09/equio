package com.equio.backend.insights.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SpendingTextNormalizerTest {
    private final SpendingTextNormalizer normalizer = new SpendingTextNormalizer();

    @Test
    void normalizesCaseSpacesAndTicketReferencesWhileProtectingMeaningfulNumbers() {
        var ticketed = normalizer.normalize("  Café   #0421  ");
        var plain = normalizer.normalize("cafe");
        assertTrue(ticketed.usefulNote());
        assertEquals("cafe", ticketed.baselineKey());
        assertEquals(plain.baselineKey(), ticketed.baselineKey());
        assertTrue(normalizer.areEquivalentsByExactRule(ticketed, plain));
        assertEquals("  Café   #0421  ", ticketed.raw());

        var sevenEleven = normalizer.normalize("7 Eleven ticket 98412");
        assertEquals("7 eleven", sevenEleven.baselineKey());

        var tienda3b = normalizer.normalize("Tienda 3B op 44521");
        assertEquals("tienda 3b", tienda3b.baselineKey());

        var promo = normalizer.normalize("Café 2x1 ref: 1020");
        assertEquals("cafe 2x1", promo.baselineKey());

        var packaged = normalizer.normalize("Café molido 250 g");
        assertEquals("cafe molido 250 g", packaged.baselineKey());
        assertTrue(packaged.packagedGoods());
    }

    @Test
    void protectsAccentSensitiveHomographsFromBlindMerging() {
        var papa = normalizer.normalize("papa");
        var dad = normalizer.normalize("papá");
        assertFalse(normalizer.areEquivalentsByExactRule(papa, dad));
        assertNotEquals(papa.baselineKey(), dad.baselineKey());

        var te = normalizer.normalize("té");
        var teNoAccent = normalizer.normalize("te");
        assertFalse(normalizer.areEquivalentsByExactRule(te, teNoAccent));
    }

    @Test
    void rejectsBlankSymbolOnlyAndIsolatedPaymentMethodsAsNotUseful() {
        for (String nonUseful : new String[]{"", "   ", "...", "---", "a", "Yape", "PLIN", "Tarjeta", "Efectivo", "POS", "Cash"}) {
            var result = normalizer.normalize(nonUseful);
            assertFalse(result.usefulNote(), "Expected not useful for: " + nonUseful);
            assertEquals("", result.baselineKey());
        }
    }

    @Test
    void flagsMultiProductMerchantsAndDistinguishesUberFromUberEats() {
        var tambo = normalizer.normalize("Tambo");
        assertTrue(tambo.usefulNote());
        assertTrue(tambo.genericMerchant());

        var uber = normalizer.normalize("Uber");
        var uberEats = normalizer.normalize("Uber Eats");
        assertTrue(uber.genericMerchant());
        assertTrue(uberEats.genericMerchant());
        assertFalse(uber.deliveryService());
        assertTrue(uberEats.deliveryService());
        assertNotEquals(uber.baselineKey(), uberEats.baselineKey());
    }

    @Test
    void excludesServiceAndTelecomPackagesFromPackagedGoodsFlag() {
        for (String service : new String[]{"envío paquete", "envio de paquete", "paquete courier",
                "paquete de megas", "paquete datos", "paquete internet", "paquete turístico"}) {
            assertFalse(normalizer.normalize(service).packagedGoods(),
                    "Expected packagedGoods=false for: " + service);
        }
        for (String grocery : new String[]{"paquete galletas", "paquete de café", "paquete fideos 500 g",
                "gaseosa 3L", "arroz bolsa 5kg"}) {
            assertTrue(normalizer.normalize(grocery).packagedGoods(),
                    "Expected packagedGoods=true for: " + grocery);
        }
    }
}
