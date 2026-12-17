package com.equio.backend.insights.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RadarCandidateSelectorTest {
    private static final LocalDate CLOSING_DAY = LocalDate.of(2026, 11, 30);
    private static final RadarTypes.RadarWindow WINDOW = RadarTypes.RadarWindow.closingOn(CLOSING_DAY);
    private final RadarCandidateSelector selector = new RadarCandidateSelector();

    @Test
    void noveltyRequiresExact25PercentDeltaAndTwoNewPurchaseDates() {
        String patternId = "v1_" + "a".repeat(64);
        LocalDate lastMaxDate = LocalDate.of(2026, 11, 15);
        var pref = new RadarTypes.PatternPreferenceSnapshot(
                patternId, RadarTypes.EvidenceType.NOTE, null, "Café", false, false,
                LocalDate.of(2026, 11, 16), new BigDecimal("100.00"), "PEN", null, lastMaxDate);

        // Exact 25.00% increase (125.00) + 2 new dates (Nov 18, Nov 22) -> PASS
        var exact25 = group(patternId, "125.00", List.of(
                LocalDate.of(2026, 11, 5), LocalDate.of(2026, 11, 10),
                LocalDate.of(2026, 11, 18), LocalDate.of(2026, 11, 22)), 1);
        assertTrue(selector.passesNovelty(exact25, pref));

        // 24.99% increase (124.99) + 2 new dates -> FAIL
        var below25 = group(patternId, "124.99", List.of(
                LocalDate.of(2026, 11, 5), LocalDate.of(2026, 11, 10),
                LocalDate.of(2026, 11, 18), LocalDate.of(2026, 11, 22)), 1);
        assertFalse(selector.passesNovelty(below25, pref));

        // 40% increase (140.00) but only 1 new date (plus retroactive old dates) -> FAIL
        var oneNewDate = group(patternId, "140.00", List.of(
                LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 10),
                LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 20)), 1);
        assertFalse(selector.passesNovelty(oneNewDate, pref));

        // Zero prior subtotal: never divide by zero -> PASS when >= 2 new dates
        var zeroPref = new RadarTypes.PatternPreferenceSnapshot(
                patternId, RadarTypes.EvidenceType.NOTE, null, "Café", false, false,
                LocalDate.of(2026, 11, 16), BigDecimal.ZERO, "PEN", null, lastMaxDate);
        assertTrue(selector.passesNovelty(exact25, zeroPref));
    }

    @Test
    void relegatesNecessaryPatternsAndSkipsMutedPatternsDeterministically() {
        String pMuted = "v1_" + "1".repeat(64);
        String pNecessary = "v1_" + "2".repeat(64);
        String pNormal = "v1_" + "3".repeat(64);

        var dates = List.of(LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 9),
                LocalDate.of(2026, 11, 16), LocalDate.of(2026, 11, 23));
        var gMuted = group(pMuted, "500.00", dates, 2);
        var gNecessary = group(pNecessary, "300.00", dates, 2);
        var gNormal = group(pNormal, "80.00", dates, 1);

        var prefs = Map.of(
                pMuted, new RadarTypes.PatternPreferenceSnapshot(pMuted, RadarTypes.EvidenceType.NOTE, null, "A", true, false, null, null, null, null, null),
                pNecessary, new RadarTypes.PatternPreferenceSnapshot(pNecessary, RadarTypes.EvidenceType.NOTE, null, "B", false, true, null, null, null, null, null)
        );

        // Non-necessary wins over necessary even with lower subtotal; muted is excluded.
        var res = selector.select(List.of(gMuted, gNecessary, gNormal), prefs);
        assertTrue(res.winner().isPresent());
        assertEquals(pNormal, res.winner().get().patternId());
        assertEquals(List.of(gNormal, gNecessary), res.winners());
        var other = group("other", "60.00", dates, 1);
        var third = group("third", "40.00", dates, 1);
        assertEquals(List.of(gNormal, other, third),
                selector.select(List.of(gNecessary, third, gMuted, other, gNormal), prefs).winners());

        // When only necessary remains, it can still be chosen (relegated, not blocked).
        var resOnlyNecessary = selector.select(List.of(gMuted, gNecessary), prefs);
        assertTrue(resOnlyNecessary.winner().isPresent());
        assertEquals(pNecessary, resOnlyNecessary.winner().get().patternId());

        // When all habits are muted -> NO winner with ALL_MUTED discard reason.
        var resAllMuted = selector.select(List.of(gMuted), prefs);
        assertTrue(resAllMuted.winner().isEmpty());
        assertEquals("ALL_MUTED", resAllMuted.discardReason());
    }

    private RadarTypes.AnalyzedGroup group(String patternId, String subtotal, List<LocalDate> dates, int continuityBlocks) {
        List<RadarTypes.AnalyzedItem> items = new java.util.ArrayList<>();
        long id = 1;
        for (LocalDate d : dates) {
            items.add(new RadarTypes.AnalyzedItem(
                    id++, "v1_" + "f".repeat(64), d.atTime(9, 0), new BigDecimal("25.00"),
                    true, RadarTypes.ItemInclusionReason.FREQUENT_GROUP_REFERENCE));
        }
        return new RadarTypes.AnalyzedGroup(
                patternId, "note:test", RadarTypes.EvidenceType.NOTE, null, "Test", WINDOW, "PEN",
                null, RadarTypes.LimitSource.NONE, false,
                dates.size(), new BigDecimal(subtotal), dates.size(), new BigDecimal(subtotal),
                dates.size(), 21, dates.getFirst(), dates.getLast(),
                continuityBlocks >= 1 ? 3 : 0, continuityBlocks >= 2 ? 3 : 0,
                BigDecimal.ZERO, BigDecimal.ZERO, null, null, null, 3,
                true, true, SpendingPatternAnalyzer.computeShadowStats(List.of(new BigDecimal("25.00"))),
                items, List.of()
        );
    }
}
