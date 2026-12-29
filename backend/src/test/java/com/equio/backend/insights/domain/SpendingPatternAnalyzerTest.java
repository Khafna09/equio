package com.equio.backend.insights.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Reproducible test cases covering every invariant and edge case in SPENDING_RADAR_PLAN §10.2 & SPEC §5.
 */
class SpendingPatternAnalyzerTest {
    private static final LocalDate CLOSING_DAY = LocalDate.of(2026, 11, 30);
    private static final RadarTypes.RadarWindow WINDOW = RadarTypes.RadarWindow.closingOn(CLOSING_DAY);

    private final SpendingTextNormalizer normalizer = new SpendingTextNormalizer();
    private final SpendingPatternAnalyzer analyzer = new SpendingPatternAnalyzer();
    private final AtomicLong idSeq = new AtomicLong(1);

    @Test
    void enforcesColdStartThresholdsFor9Expenses10In13DaysAnd10In14Days() {
        List<RadarTypes.EligibleExpense> nine = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            nine.add(expense(CLOSING_DAY.minusDays(i * 2L), "10.00", "Otros " + i, null, null));
        }
        assertEquals(RadarTypes.EvaluationOutcome.LEARNING, runAnalysis(nine, null, null, List.of()).initialOutcome());

        List<RadarTypes.EligibleExpense> tenIn13Days = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            tenIn13Days.add(expense(CLOSING_DAY.minusDays(i == 9 ? 13 : i), "10.00", "Otros " + i, null, null));
        }
        assertEquals(RadarTypes.EvaluationOutcome.LEARNING, runAnalysis(tenIn13Days, null, null, List.of()).initialOutcome());

        List<RadarTypes.EligibleExpense> tenIn14Days = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            tenIn14Days.add(expense(CLOSING_DAY.minusDays(i == 9 ? 14 : i), "10.00", "Otros " + i, null, null));
        }
        assertNotEquals(RadarTypes.EvaluationOutcome.LEARNING, runAnalysis(tenIn14Days, null, null, List.of()).initialOutcome());
    }

    @Test
    void evaluates2000RowsAndReturnsHistoryLimitedAt2001WithoutTruncatedTotals() {
        List<RadarTypes.EligibleExpense> twoThousand = new ArrayList<>();
        for (int i = 0; i < 2000; i++) {
            twoThousand.add(expense(CLOSING_DAY.minusDays(i % 80), "10.00", "Gasto " + (i % 50), null, null));
        }
        var ok = runAnalysis(twoThousand, null, null, List.of());
        assertNotEquals(RadarTypes.EvaluationOutcome.HISTORY_LIMITED, ok.initialOutcome());

        List<RadarTypes.EligibleExpense> twoThousandOne = new ArrayList<>(twoThousand);
        twoThousandOne.add(expense(CLOSING_DAY, "10.00", "Extra", null, null));
        var limited = runAnalysis(twoThousandOne, null, null, List.of());
        assertEquals(RadarTypes.EvaluationOutcome.HISTORY_LIMITED, limited.initialOutcome());
        assertTrue(limited.groups().isEmpty());
    }

    @Test
    void enforcesTemporalHabitRule1148Passes1147FailsAndFourSundaysPass() {
        // Days 1, 1, 4, 8 -> span 7 days, 3 distinct dates, 4 purchases -> PASS
        List<RadarTypes.EligibleExpense> pass1148 = fillerHistory();
        pass1148.add(expense(LocalDate.of(2026, 11, 1), "8.00", "Café", 1L, "Comida"));
        pass1148.add(expense(LocalDate.of(2026, 11, 1), "8.00", "Café", 1L, "Comida"));
        pass1148.add(expense(LocalDate.of(2026, 11, 4), "8.00", "Café", 1L, "Comida"));
        pass1148.add(expense(LocalDate.of(2026, 11, 8), "8.00", "Café", 1L, "Comida"));
        var groupPass = findGroup(runAnalysis(pass1148, null, null, List.of()), "note:cafe");
        assertTrue(groupPass.meetsHabitRule());
        assertEquals(7, groupPass.spanDays());
        assertEquals(3, groupPass.distinctDates());

        // Days 1, 1, 4, 7 -> span 6 days -> FAIL
        List<RadarTypes.EligibleExpense> fail1147 = fillerHistory();
        fail1147.add(expense(LocalDate.of(2026, 11, 1), "8.00", "Café", 1L, "Comida"));
        fail1147.add(expense(LocalDate.of(2026, 11, 1), "8.00", "Café", 1L, "Comida"));
        fail1147.add(expense(LocalDate.of(2026, 11, 4), "8.00", "Café", 1L, "Comida"));
        fail1147.add(expense(LocalDate.of(2026, 11, 7), "8.00", "Café", 1L, "Comida"));
        var groupFail = findGroup(runAnalysis(fail1147, null, null, List.of()), "note:cafe");
        assertFalse(groupFail.meetsHabitRule());
        assertEquals(6, groupFail.spanDays());

        // Four Sundays (Nov 1, 8, 15, 22) -> NOT excluded for being same weekday!
        List<RadarTypes.EligibleExpense> sundays = fillerHistory();
        sundays.add(expense(LocalDate.of(2026, 11, 1), "15.00", "Helado", 1L, "Comida"));
        sundays.add(expense(LocalDate.of(2026, 11, 8), "15.00", "Helado", 1L, "Comida"));
        sundays.add(expense(LocalDate.of(2026, 11, 15), "15.00", "Helado", 1L, "Comida"));
        sundays.add(expense(LocalDate.of(2026, 11, 22), "15.00", "Helado", 1L, "Comida"));
        var sundayGroup = findGroup(runAnalysis(sundays, null, null, List.of()), "note:helado");
        assertTrue(sundayGroup.meetsHabitRule());
        assertEquals(4, sundayGroup.distinctDates());
    }

    @Test
    void computesExactSubtotalAndTotalWithPersonalLimitFor6x10And2x22() {
        List<RadarTypes.EligibleExpense> list = fillerHistory();
        for (int i = 0; i < 6; i++) {
            list.add(expense(CLOSING_DAY.minusDays(i * 3L), "10.00", "Café", 1L, "Comida"));
        }
        list.add(expense(CLOSING_DAY.minusDays(2), "22.00", "Café", 1L, "Comida"));
        list.add(expense(CLOSING_DAY.minusDays(5), "22.00", "Café", 1L, "Comida"));

        var group = findGroup(runAnalysis(list, new BigDecimal("10.00"), "PEN", List.of()), "note:cafe");
        assertTrue(group.meetsHabitRule());
        assertEquals(RadarTypes.LimitSource.PERSONAL, group.limitSource());
        assertEquals(6, group.includedCount());
        assertEquals(0, new BigDecimal("60.00").compareTo(group.includedSubtotal()));
        assertEquals(8, group.totalCount());
        assertEquals(0, new BigDecimal("104.00").compareTo(group.totalAmount()));
        assertEquals(2, group.block0Items().stream()
                .filter(i -> i.reason() == RadarTypes.ItemInclusionReason.ABOVE_PERSONAL_LIMIT).count());
    }

    @Test
    void eliminates50PercentRuleAndPreservesFrequentReferenceForHomogeneousAndZeroMadGroups() {
        // 4 x 5 and 5 x 50 with limit 5 -> subtotal 20, total 270
        List<RadarTypes.EligibleExpense> mixed = fillerHistory();
        for (int i = 0; i < 4; i++) {
            mixed.add(expense(CLOSING_DAY.minusDays(i * 4L), "5.00", "Snack", 1L, "Comida"));
        }
        for (int i = 0; i < 5; i++) {
            mixed.add(expense(CLOSING_DAY.minusDays(i * 4L + 1), "50.00", "Snack", 1L, "Comida"));
        }
        var withLimit = findGroup(runAnalysis(mixed, new BigDecimal("5.00"), "PEN", List.of()), "note:snack");
        assertTrue(withLimit.meetsHabitRule());
        assertEquals(0, new BigDecimal("20.00").compareTo(withLimit.includedSubtotal()));
        assertEquals(0, new BigDecimal("270.00").compareTo(withLimit.totalAmount()));

        // Without limit: frequent group reference = 270, NOT labeled small or forced to 50%
        var auto = findGroup(runAnalysis(mixed, null, null, List.of()), "note:snack");
        assertEquals(RadarTypes.LimitSource.NONE, auto.limitSource());
        assertEquals(0, new BigDecimal("270.00").compareTo(auto.includedSubtotal()));

        // 8, 9, 10, 11, 12, 13 without reliable cut -> frequent group of 63, not arbitrarily cut to 38
        List<RadarTypes.EligibleExpense> tight = fillerHistory();
        int[] prices = {8, 9, 10, 11, 12, 13};
        for (int i = 0; i < prices.length; i++) {
            tight.add(expense(CLOSING_DAY.minusDays(i * 3L), prices[i] + ".00", "Jugo", 1L, "Comida"));
        }
        var tightGroup = findGroup(runAnalysis(tight, null, null, List.of()), "note:jugo");
        assertEquals(0, new BigDecimal("63.00").compareTo(tightGroup.includedSubtotal()));
        assertNull(tightGroup.shadowStats().shadowLogGapCut());

        // 4 x 300 with MAD == 0 -> no division by zero, zeroMad == true, LimitSource.NONE
        List<RadarTypes.EligibleExpense> highFixed = fillerHistory();
        for (int i = 0; i < 4; i++) {
            highFixed.add(expense(CLOSING_DAY.minusDays(i * 5L), "300.00", "Consultoría", 2L, "Servicios"));
        }
        var zeroMadGroup = findGroup(runAnalysis(highFixed, null, null, List.of()), "note:consultoria");
        assertTrue(zeroMadGroup.shadowStats().zeroMad());
        assertEquals(RadarTypes.LimitSource.NONE, zeroMadGroup.limitSource());
        assertEquals(0, new BigDecimal("1200.00").compareTo(zeroMadGroup.includedSubtotal()));
    }

    @Test
    void computesConditionalAnnualScenarioOnlyWithThreeDistinctDatesInEachPriorBlock() {
        List<RadarTypes.EligibleExpense> list = fillerHistory();
        // Block 0: 9 purchases x 10 = 90 across 9 dates
        for (int i = 0; i < 9; i++) {
            list.add(expense(CLOSING_DAY.minusDays(i * 2L), "10.00", "Café", 1L, "Comida"));
        }
        // Block 1: 9 purchases x 10 = 90 across 9 dates (days 31..47)
        for (int i = 0; i < 9; i++) {
            list.add(expense(CLOSING_DAY.minusDays(31 + i * 2L), "10.00", "Café", 1L, "Comida"));
        }
        // Block 2: 9 purchases x 10 = 90 across 9 dates (days 61..77)
        for (int i = 0; i < 9; i++) {
            list.add(expense(CLOSING_DAY.minusDays(61 + i * 2L), "10.00", "Café", 1L, "Comida"));
        }

        var group = findGroup(runAnalysis(list, null, null, List.of()), "note:cafe");
        assertNotNull(group.annualScenario());
        // 270 * 365 / 90 = 1095.00
        assertEquals(0, new BigDecimal("1095.00").compareTo(group.annualScenario().setScale(2, RoundingMode.HALF_UP)));

        // Remove block 2 down to 2 distinct dates -> annualScenario must be null
        List<RadarTypes.EligibleExpense> insufficientPrior = new ArrayList<>(list.stream()
                .filter(e -> WINDOW.blockIndex(e.localDate()) != 2 || !"Café".equals(e.description()))
                .toList());
        insufficientPrior.add(expense(CLOSING_DAY.minusDays(65), "10.00", "Café", 1L, "Comida"));
        insufficientPrior.add(expense(CLOSING_DAY.minusDays(70), "10.00", "Café", 1L, "Comida"));
        var noProjection = findGroup(runAnalysis(insufficientPrior, null, null, List.of()), "note:cafe");
        assertNull(noProjection.annualScenario());
    }

    @Test
    void suspendsComparisonWhenPersonalLimitCurrencyMismatchesProfileCurrency() {
        List<RadarTypes.EligibleExpense> list = fillerHistory();
        for (int i = 0; i < 5; i++) {
            list.add(expense(CLOSING_DAY.minusDays(i * 3L), "10.00", "Café", 1L, "Comida"));
        }
        var group = findGroup(runAnalysis(list, new BigDecimal("10.00"), "USD", List.of()), "note:cafe");
        assertTrue(group.limitCurrencyMismatch());
        assertFalse(group.meetsHabitRule());
        assertNull(group.comparisonDelta());
        assertNull(group.annualScenario());
    }

    private SpendingPatternAnalyzer.AnalysisResult runAnalysis(
            List<RadarTypes.EligibleExpense> expenses,
            BigDecimal limit,
            String limitCurrency,
            List<RadarTypes.UserExclusion> exclusions
    ) {
        var buckets = SpendingPatternAnalyzer.buildBaselineBuckets(expenses, normalizer, this::fakePatternId);
        return analyzer.analyze(new SpendingPatternAnalyzer.AnalysisInput(
                WINDOW, "PEN", limit, limitCurrency, expenses, buckets, exclusions));
    }

    private RadarTypes.AnalyzedGroup findGroup(SpendingPatternAnalyzer.AnalysisResult res, String canonical) {
        return res.groups().stream()
                .filter(g -> g.canonicalIdentity().equals(canonical))
                .findFirst()
                .orElseThrow();
    }

    private List<RadarTypes.EligibleExpense> fillerHistory() {
        List<RadarTypes.EligibleExpense> list = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            list.add(expense(CLOSING_DAY.minusDays(i * 6L + 1), "45.00", "Varios " + i, null, null));
        }
        return list;
    }

    private RadarTypes.EligibleExpense expense(LocalDate date, String amount, String desc, Long catId, String catName) {
        return new RadarTypes.EligibleExpense(
                idSeq.getAndIncrement(), 0L, date.atTime(10, 0), new BigDecimal(amount), desc, catId, catName);
    }

    private String fakePatternId(String canonical) {
        String hex = Integer.toHexString(canonical.hashCode());
        return "v1_" + ("0".repeat(64) + hex).substring(hex.length());
    }
}
