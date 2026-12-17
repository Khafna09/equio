package com.equio.backend.insights.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RadarWordingResolverTest {
    private static final LocalDate END = LocalDate.of(2026, 12, 15);

    @Test
    void d003KeepsVariantIdsAndOnlyCombinesMatchingIngredients() {
        var expenses = new ArrayList<RadarTypes.EligibleExpense>();
        add(expenses, "jugo naranja", "7.00", 1L, 4, 11, 17, 23);
        add(expenses, "jugo de naranja", "7.50", 1L, 7, 15, 26);
        add(expenses, "jugo caja 1L", "7.00", 2L, 2, 14, 26);
        add(expenses, "pan con palta", "6.00", 1L, 5, 10, 16, 23, 29);
        add(expenses, "pan palta", "6.50", 1L, 7, 19, 27);
        add(expenses, "pan con pollo", "6.50", 1L, 3, 11, 17, 25);
        var result = RadarWordingResolver.resolve(baseline(expenses), Map.of(), Map.of());
        assertEquals(Set.of("note:jugo naranja", "note:pan con palta"), result.joinedRoots());
        var analysis = new SpendingPatternAnalyzer().analyze(new SpendingPatternAnalyzer.AnalysisInput(
                RadarTypes.RadarWindow.closingOn(END), "PEN", BigDecimal.valueOf(15), "PEN",
                expenses, result.groups(), List.of()));
        var totals = new java.util.HashMap<String, BigDecimal>();
        analysis.groups().forEach(g -> totals.put(g.patternId(), g.includedSubtotal()));
        assertEquals(Map.of("note:jugo naranja", new BigDecimal("50.50"), "note:jugo caja 1l", new BigDecimal("21.00"),
                "note:pan con palta", new BigDecimal("49.50"), "note:pan con pollo", new BigDecimal("26.00")), totals);
        var juice = analysis.groups().stream().filter(g -> g.patternId().equals("note:jugo naranja")).findFirst().orElseThrow();
        assertEquals(7, juice.includedCount());
        assertEquals(2, juice.block0Items().stream().map(RadarTypes.AnalyzedItem::memberId).distinct().count());
    }

    @Test
    void avoidsAmbiguousModifiersNegationQuantitiesAndContradictoryCategories() {
        for (var notes : List.of(List.of("pan queso", "pan con queso", "pan de queso"),
                List.of("pan queso", "pan sin queso"), List.of("pan queso", "queso con pan"),
                List.of("cafe leche", "cafe con leche 250g"), List.of("cafe leche", "cafe con leche #123"),
                List.of("torta papa", "torta de papá"), List.of("recarga", "recarga cel"),
                List.of("pan con queso", "pan con pollo"), List.of("cafe", "cafe molido"))) {
            var rows = new ArrayList<RadarTypes.EligibleExpense>();
            for (var note : notes) add(rows, note, "5.00", 1L, 1, 10);
            assertEquals(notes.size(), RadarWordingResolver.resolve(baseline(rows), Map.of(), Map.of()).groups().size(),
                    notes::toString);
        }
        var rows = new ArrayList<RadarTypes.EligibleExpense>();
        add(rows, "jugo naranja", "7", 1L, 1, 15);
        add(rows, "jugo de naranja", "7", 2L, 2, 16);
        assertTrue(RadarWordingResolver.resolve(baseline(rows), Map.of(), Map.of()).joinedRoots().isEmpty());
    }

    @Test
    void respectsCorrectionsAndKeepsPreviouslyNotifiedIdentityEvenIfLessFrequent() {
        var rows = new ArrayList<RadarTypes.EligibleExpense>();
        add(rows, "jugo naranja", "7", null, 1, 15, 27);
        add(rows, "jugo de naranja", "7", null, 2, 16);
        var baseline = baseline(rows);
        String root = "note:jugo de naranja";
        assertEquals(2, RadarWordingResolver.resolve(baseline,
                Map.of(root, Set.of("variant:jugo naranja")), Map.of()).groups().size());
        for (int flag = 0; flag < 3; flag++) {
            var prior = new RadarTypes.PatternPreferenceSnapshot(root, RadarTypes.EvidenceType.NOTE, null,
                    "jugo de naranja", flag == 1, flag == 2, END.minusDays(7), BigDecimal.TEN, "PEN", null, null);
            var result = RadarWordingResolver.resolve(baseline, Map.of(), Map.of(root, prior));
            if (flag == 0) assertEquals(Set.of(root), result.joinedRoots());
            else assertEquals(2, result.groups().size());
        }
    }

    private static List<SpendingPatternAnalyzer.GroupBucket> baseline(List<RadarTypes.EligibleExpense> rows) {
        return SpendingPatternAnalyzer.buildBaselineBuckets(rows, new SpendingTextNormalizer(), key -> key);
    }

    private static void add(List<RadarTypes.EligibleExpense> rows, String note, String price, Long category, int... ages) {
        for (int age : ages) {
            rows.add(new RadarTypes.EligibleExpense(rows.size() + 1L, 0L, END.minusDays(age - 1L).atTime(9, 0),
                    new BigDecimal(price), note, category, null));
        }
    }
}
