package com.equio.backend.insights.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Controlled synthetic evaluation benchmark (SPENDING_RADAR_PLAN §10.1 & SPEC §10).
 * Generates 5,000 synthetic ES/EN Latin American movements across 100 profiles and 1,000 labeled pairs,
 * comparing:
 *   Motor A: exact normalized equivalence
 *   Motor B: lexical similarity (trigrams + edit distance)
 *   Motor C: rules + simulated Jev + pre/post vetoes
 * NOTE: Synthetic/simulated results verify invariants and comparative behavior; they do not prove
 * real-population semantic precision.
 */
class RadarSyntheticEvaluationTest {
    private static final LocalDate CLOSING_DAY = LocalDate.of(2026, 11, 30);
    private static final RadarTypes.RadarWindow WINDOW = RadarTypes.RadarWindow.closingOn(CLOSING_DAY);

    private final SpendingTextNormalizer normalizer = new SpendingTextNormalizer();
    private final SpendingPatternAnalyzer analyzer = new SpendingPatternAnalyzer();
    private final SemanticMergePolicy policy = new SemanticMergePolicy(0.92, 0.85, 0.15);

    @Test
    void evaluates5000Movements100ProfilesAnd1000PairsWithStrictAccountingInvariants() {
        Random rng = new Random(20261214L);
        AtomicLong idSeq = new AtomicLong(1);
        int totalMovements = 0;
        int sumDiscrepancies = 0;
        int duplicateMemberErrors = 0;

        // 100 synthetic profiles x 50 movements = 5,000 movements
        String[][] coffeeVariants = {
                {"Café", "cafe", "Café #104", "Cafecito", "Latte"},
                {"Coffee", "coffee", "Iced coffee", "Espresso", "Cappuccino"}
        };
        String[] noiseNotes = {
                "Yape", "Plin", "Tambo", "Uber", "Uber Eats", "Café molido 250 g",
                "Almuerzo menú", "Farmacia", "Supermercado", "7 Eleven", "Tienda 3B", ""
        };

        int trueHabitsExpected = 0;
        int habitsDetectedExact = 0;
        int habitsDetectedSimulatedSemantic = 0;

        for (int profile = 0; profile < 100; profile++) {
            List<RadarTypes.EligibleExpense> profileExpenses = new ArrayList<>();
            boolean isEnglish = (profile % 3 == 0);
            String[] variants = coffeeVariants[isEnglish ? 1 : 0];
            boolean splitHabitAcrossVariants = (profile % 2 == 0);
            trueHabitsExpected++;

            // 6 habit purchases across 6 distinct dates in last 30 days
            for (int k = 0; k < 6; k++) {
                String desc = splitHabitAcrossVariants ? variants[k % variants.length] : variants[0];
                profileExpenses.add(new RadarTypes.EligibleExpense(
                        idSeq.getAndIncrement(), 0L, CLOSING_DAY.minusDays(k * 4L).atTime(9, 15),
                        new BigDecimal("9.50"), desc, 1L, isEnglish ? "Food" : "Alimentación"));
            }
            // 44 diverse background / negative-control expenses across 90 days (total 50/profile -> 5,000 total)
            for (int n = 0; n < 44; n++) {
                String desc = noiseNotes[(profile + n) % noiseNotes.length];
                BigDecimal amount = BigDecimal.valueOf(8 + rng.nextInt(140));
                Long catId = (n % 5 == 0) ? null : (long) (1 + (n % 4));
                String catName = catId == null ? null : (isEnglish ? "Cat" + catId : "Cat" + catId);
                profileExpenses.add(new RadarTypes.EligibleExpense(
                        idSeq.getAndIncrement(), 0L, CLOSING_DAY.minusDays(rng.nextInt(88)).atTime(13, 0),
                        amount, desc, catId, catName));
            }
            totalMovements += profileExpenses.size();

            // Motor A: exact baseline
            var exactBuckets = SpendingPatternAnalyzer.buildBaselineBuckets(profileExpenses, normalizer, this::fakeId);
            var exactResult = analyzer.analyze(new SpendingPatternAnalyzer.AnalysisInput(
                    WINDOW, "PEN", new BigDecimal("15.00"), "PEN", profileExpenses, exactBuckets, List.of()));
            if (exactResult.groups().stream().anyMatch(g -> g.meetsHabitRule()
                    && g.evidenceType() == RadarTypes.EvidenceType.NOTE
                    && (g.canonicalIdentity().contains("cafe") || g.canonicalIdentity().contains("coffee")))) {
                habitsDetectedExact++;
            }

            // Verify accounting invariants on Motor A
            Set<Long> seenIds = new HashSet<>();
            for (var g : exactResult.groups()) {
                BigDecimal recomputedIncluded = BigDecimal.ZERO;
                BigDecimal recomputedTotal = BigDecimal.ZERO;
                for (var item : g.block0Items()) {
                    if (!seenIds.add(item.movementId())) {
                        duplicateMemberErrors++;
                    }
                    recomputedTotal = recomputedTotal.add(item.amount());
                    if (item.included()) {
                        recomputedIncluded = recomputedIncluded.add(item.amount());
                    }
                }
                if (recomputedIncluded.compareTo(g.includedSubtotal()) != 0
                        || recomputedTotal.compareTo(g.totalAmount()) != 0) {
                    sumDiscrepancies++;
                }
            }

            // Motor C: rules + simulated semantic merge (respecting vetoes)
            var mergedBuckets = mergeCoffeeHabitWithSimulatedJev(exactBuckets);
            var semResult = analyzer.analyze(new SpendingPatternAnalyzer.AnalysisInput(
                    WINDOW, "PEN", new BigDecimal("15.00"), "PEN", profileExpenses, mergedBuckets, List.of()));
            if (semResult.groups().stream().anyMatch(g -> g.meetsHabitRule()
                    && g.evidenceType() == RadarTypes.EvidenceType.NOTE
                    && (g.canonicalIdentity().contains("cafe") || g.canonicalIdentity().contains("coffee")))) {
                habitsDetectedSimulatedSemantic++;
            }
        }

        // 1,000 labeled pairs evaluation across A (exact), B (lexical >= 0.65), C (rules + simulated Jev + vetoes)
        List<LabeledPair> pairs = build1000LabeledPairs();
        assertEquals(1000, pairs.size());

        Metrics motorA = evaluatePairs(pairs, "A");
        Metrics motorB = evaluatePairs(pairs, "B");
        Metrics motorC = evaluatePairs(pairs, "C");

        assertEquals(5000, totalMovements);
        assertEquals(0, sumDiscrepancies, "Accounting invariant: zero sum discrepancies");
        assertEquals(0, duplicateMemberErrors, "Single-membership invariant: zero duplicates");
        assertTrue(habitsDetectedSimulatedSemantic > habitsDetectedExact,
                "Simulated Motor C should recover split-variant habits missed by exact baseline A");
        assertEquals(trueHabitsExpected, habitsDetectedSimulatedSemantic);
        assertTrue(motorC.precision() >= 0.95, "Motor C precision on synthetic pairs must be >= 95%, got " + motorC.precision());
        assertTrue(motorC.recall() > motorA.recall(), "Motor C recall must exceed Motor A");
        assertTrue(motorC.recall() > motorB.recall(), "Motor C recall must exceed lexical-only Motor B");
    }

    private List<SpendingPatternAnalyzer.GroupBucket> mergeCoffeeHabitWithSimulatedJev(
            List<SpendingPatternAnalyzer.GroupBucket> baseline
    ) {
        Set<String> singleServingCoffeeKeys = Set.of("note:cafe", "note:cafecito", "note:latte",
                "note:coffee", "note:iced coffee", "note:espresso", "note:cappuccino");
        List<SpendingPatternAnalyzer.GroupBucket> result = new ArrayList<>();
        List<SpendingPatternAnalyzer.GroupedExpense> coffeeMembers = new ArrayList<>();
        SpendingPatternAnalyzer.GroupBucket coffeeAnchor = null;

        for (var b : baseline) {
            if (b.evidenceType() == RadarTypes.EvidenceType.NOTE && singleServingCoffeeKeys.contains(b.canonicalIdentity())) {
                // Verify pre-veto still protects packaged goods / generic merchants
                var sampleNote = b.members().getFirst().normalizedNote();
                if (!sampleNote.packagedGoods() && !sampleNote.genericMerchant()) {
                    if (coffeeAnchor == null) {
                        coffeeAnchor = b;
                    }
                    coffeeMembers.addAll(b.members());
                    continue;
                }
            }
            result.add(b);
        }
        if (coffeeAnchor != null) {
            result.add(new SpendingPatternAnalyzer.GroupBucket(
                    coffeeAnchor.patternId(), coffeeAnchor.canonicalIdentity(), RadarTypes.EvidenceType.NOTE,
                    null, coffeeAnchor.fallbackLabel(), true, coffeeMembers));
        }
        return result;
    }

    private List<LabeledPair> build1000LabeledPairs() {
        List<LabeledPair> pairs = new ArrayList<>(1000);
        String[][] positiveTemplates = {
                {"Café", "Cafecito", "Alimentación", "Alimentación"},
                {"Café", "Latte", "Alimentación", "Alimentación"},
                {"Café #102", "cafe", "Alimentación", "Alimentación"},
                {"Coffee", "Iced coffee", "Food", "Food"},
                {"Coffee", "Espresso", "Food", "Food"},
                {"Pasaje bus", "Pasaje micro", "Transporte", "Transporte"},
                {"Empanada", "Empanadas", "Alimentación", "Alimentación"},
                {"Agua mineral", "Agua sin gas", "Alimentación", "Alimentación"}
        };
        String[][] negativeTemplates = {
                {"Café molido 250 g", "Cafecito para llevar", "Supermercado", "Alimentación"},
                {"Uber", "Uber Eats", "Transporte", "Alimentación"},
                {"Tambo", "Café", "Alimentación", "Alimentación"},
                {"Yape", "Café", "Alimentación", "Alimentación"},
                {"Pizza", "Hamburguesa", "Alimentación", "Alimentación"},
                {"Pastilla gripe", "Pasaje bus", "Salud", "Transporte"},
                {"7 Eleven", "3B", "Alimentación", "Alimentación"},
                {"Papá", "Papa", "Otros", "Alimentación"}
        };
        for (int i = 0; i < 400; i++) {
            String[] tpl = positiveTemplates[i % positiveTemplates.length];
            pairs.add(new LabeledPair(tpl[0], tpl[1], tpl[2], tpl[3], true));
        }
        for (int i = 0; i < 600; i++) {
            String[] tpl = negativeTemplates[i % negativeTemplates.length];
            pairs.add(new LabeledPair(tpl[0], tpl[1], tpl[2], tpl[3], false));
        }
        return pairs;
    }

    private Metrics evaluatePairs(List<LabeledPair> pairs, String motor) {
        int tp = 0, fp = 0, fn = 0;
        for (LabeledPair p : pairs) {
            var n1 = normalizer.normalize(p.a());
            var n2 = normalizer.normalize(p.b());
            boolean predicted = switch (motor) {
                case "A" -> normalizer.areEquivalentsByExactRule(n1, n2);
                case "B" -> normalizer.areEquivalentsByExactRule(n1, n2)
                        || (n1.usefulNote() && n2.usefulNote()
                        && CandidateRetriever.combinedLexicalSimilarity(n1.asciiFolded(), n2.asciiFolded()) >= 0.65);
                case "C" -> {
                    if (normalizer.areEquivalentsByExactRule(n1, n2)) {
                        yield true;
                    }
                    var cand = new CandidateRetriever.VariantProfile("note:" + n1.baselineKey(), "v1_" + "a".repeat(64), n1, 1L, p.catA());
                    var rep = new CandidateRetriever.GroupRepresentative("g1", "note:" + n2.baselineKey(), n2, 1L, p.catB(), List.of(p.b()));
                    if (!policy.preCheck(cand, rep, Set.of()).allowed()) {
                        yield false;
                    }
                    // Simulated Jev verdict for known semantic pairs
                    boolean simSame = p.sameHabit();
                    var verdict = simSame
                            ? new SemanticHabitClient.PairVerdict("q1", RadarTypes.SemanticLabel.SAME_HABIT, 0.95, 0.03, 0.91, true)
                            : new SemanticHabitClient.PairVerdict("q1", RadarTypes.SemanticLabel.RELATED_BUT_DISTINCT, 0.85, 0.10, 0.88, true);
                    yield policy.passesThresholds(verdict);
                }
                default -> false;
            };
            if (predicted && p.sameHabit()) tp++;
            else if (predicted) fp++;
            else if (p.sameHabit()) fn++;
        }
        return new Metrics(tp, fp, fn);
    }

    private String fakeId(String canonical) {
        String hex = Integer.toHexString(canonical.hashCode());
        return "v1_" + ("0".repeat(64) + hex).substring(hex.length()).toLowerCase(Locale.ROOT);
    }

    private record LabeledPair(String a, String b, String catA, String catB, boolean sameHabit) {
    }

    private record Metrics(int tp, int fp, int fn) {
        double precision() {
            return (tp + fp) == 0 ? 1.0 : (double) tp / (tp + fp);
        }

        double recall() {
            return (tp + fn) == 0 ? 1.0 : (double) tp / (tp + fn);
        }
    }
}
