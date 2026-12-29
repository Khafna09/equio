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

    @Test
    void mergesSafeExactPluralsAndBlocksExceptionsAndShortHomographs() {
        var rows = new ArrayList<RadarTypes.EligibleExpense>();
        add(rows, "impresión separata", "2.00", 1L, 1, 10, 20);
        add(rows, "impresiones separatas", "2.50", 1L, 5, 15);
        add(rows, "chifle", "4.00", 2L, 2, 12);
        add(rows, "chifles", "4.00", 2L, 4, 14, 24);
        var result = RadarWordingResolver.resolve(baseline(rows), Map.of(), Map.of());
        assertEquals(2, result.groups().size());
        assertEquals(Set.of("note:impresion separata", "note:chifles"), result.joinedRoots());

        for (var notes : List.of(
                List.of("dato", "datos"),
                List.of("sol", "soles"),
                List.of("gas", "gases"),
                List.of("mes", "meses"),
                List.of("papa", "papas"),
                List.of("papa", "papá"),
                List.of("pan", "panes"),
                List.of("impresión separata", "separata"))) {
            var blocked = new ArrayList<RadarTypes.EligibleExpense>();
            for (var note : notes) add(blocked, note, "5.00", 1L, 1, 10);
            assertEquals(notes.size(), RadarWordingResolver.resolve(baseline(blocked), Map.of(), Map.of()).groups().size(),
                    notes::toString);
        }
    }

    @Test
    void mergesExactFarePrefixOnlyWithinSameExplicitCategory() {
        var rows = new ArrayList<RadarTypes.EligibleExpense>();
        add(rows, "mototaxi", "3.00", 3L, 1, 5, 10, 15);
        add(rows, "pasaje mototaxi", "3.00", 3L, 2, 7, 12);
        add(rows, "combi", "2.50", 3L, 3, 8, 13);
        add(rows, "pasaje de combi", "2.50", 3L, 4, 9);
        add(rows, "pasaje", "2.50", 3L, 6, 11);
        add(rows, "recarga bus", "5.00", 3L, 1, 10);
        add(rows, "bus", "2.50", 3L, 2, 11);
        var result = RadarWordingResolver.resolve(baseline(rows), Map.of(), Map.of());
        assertEquals(Set.of("note:mototaxi", "note:combi"), result.joinedRoots());
        assertEquals(5, result.groups().size());

        // Missing or mismatched category, generic merchant, or ambiguous prefixes must stay separate.
        var noCat = new ArrayList<RadarTypes.EligibleExpense>();
        add(noCat, "mototaxi", "3.00", 3L, 1, 10);
        add(noCat, "pasaje mototaxi", "3.00", null, 2, 11);
        assertTrue(RadarWordingResolver.resolve(baseline(noCat), Map.of(), Map.of()).joinedRoots().isEmpty());

        var genericMetro = new ArrayList<RadarTypes.EligibleExpense>();
        add(genericMetro, "metro", "12.00", 3L, 1, 10);
        add(genericMetro, "pasaje metro", "3.20", 3L, 2, 11);
        assertTrue(RadarWordingResolver.resolve(baseline(genericMetro), Map.of(), Map.of()).joinedRoots().isEmpty());
    }

    @Test
    void d005PreservesEightLocalHabitsWithoutMergingCompetingConnectors() {
        // Recent block only: same prices and offsets as D005_cargar.sql.
        var rows = new ArrayList<RadarTypes.EligibleExpense>();
        add(rows, "pan chicharrón", "12.00", 1L, 2, 9, 17, 25);
        add(rows, "pan con chicharrón", "12.50", 1L, 5, 14, 22, 30);
        add(rows, "arroz leche", "5.00", 1L, 3, 11, 19, 27);
        add(rows, "arroz con leche", "5.50", 1L, 7, 15, 24);
        add(rows, "mate manzanilla", "4.00", 1L, 1, 8, 16, 23, 29);
        add(rows, "mate de manzanilla", "4.00", 1L, 4, 13, 21);
        add(rows, "empanada", "6.00", 1L, 2, 10, 18, 26);
        add(rows, "empanadas", "6.50", 1L, 6, 14, 22, 29);
        add(rows, "galleta", "2.50", 1L, 1, 7, 13, 20, 27);
        add(rows, "galletas", "3.00", 1L, 4, 12, 19, 25);
        add(rows, "humita", "5.00", 1L, 3, 12, 21, 28);
        add(rows, "humitas", "5.00", 1L, 8, 16, 24);
        add(rows, "colectivo", "5.00", 2L, 1, 5, 11, 17, 23, 29);
        add(rows, "pasaje colectivo", "5.00", 2L, 3, 9, 15, 21, 27);
        add(rows, "cúster", "2.00", 2L, 2, 6, 12, 18, 24, 30);
        add(rows, "pasaje cúster", "2.00", 2L, 4, 10, 16, 22, 28);
        add(rows, "pan queso", "6.00", 1L, 3, 18);
        add(rows, "pan con queso", "6.00", 1L, 10, 24);
        add(rows, "pan de queso", "6.00", 1L, 15, 28);

        var result = RadarWordingResolver.resolve(baseline(rows), Map.of(), Map.of());
        var analysis = new SpendingPatternAnalyzer().analyze(new SpendingPatternAnalyzer.AnalysisInput(
                RadarTypes.RadarWindow.closingOn(END), "PEN", BigDecimal.valueOf(15), "PEN",
                rows, result.groups(), List.of()));
        assertEquals(11, analysis.groups().size());
        assertEquals(List.of("22.00", "24.50", "32.00", "35.00", "36.50", "50.00", "55.00", "98.00"),
                analysis.groups().stream().filter(RadarTypes.AnalyzedGroup::meetsHabitRule)
                        .map(g -> g.includedSubtotal().toPlainString()).sorted().toList());
        assertEquals(3, analysis.groups().stream().filter(g -> g.patternId().endsWith("queso")
                && g.includedCount() == 2 && !g.meetsHabitRule()).count());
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
