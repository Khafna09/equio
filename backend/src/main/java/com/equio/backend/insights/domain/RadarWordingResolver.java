package com.equio.backend.insights.domain;

import com.equio.backend.insights.domain.SpendingPatternAnalyzer.GroupBucket;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Resolve strictly deterministic local wording equivalences, never arbitrary synonyms:
 * 1) Omitted connector: "A B" <-> unique "A (de|con|of|with) B".
 * 2) Exact regular singular/plural (1-3 literal words, same order, length >= 4 on changed token).
 * 3) Exact fare prefix: "X" <-> "(pasaje|pasajes|boleto|fare) [de ]X" within the same explicit category.
 * Always keeps original pattern and variant IDs for feedback and abstains on ambiguity or conflicts.
 */
public final class RadarWordingResolver {
    private static final Pattern SHORT_NOTE = Pattern.compile("(\\p{L}{3,}) (?:(de|con|of|with) )?(\\p{L}{3,})");
    private static final Pattern LITERAL_WORDS = Pattern.compile("\\p{L}{3,}(?: \\p{L}{3,}){0,2}");
    private static final Pattern FARE_NOTE = Pattern.compile("(?:(pasaje|pasajes|boleto|fare) (?:de )?)?(\\p{L}{3,})");
    private static final Set<String> QUALIFIERS = Set.of("sin", "para", "not", "without", "menos", "con", "with");
    private static final Set<String> FARE_PREFIXES = Set.of("pasaje", "pasajes", "boleto", "fare");
    private static final Set<String> PLURAL_EXCEPTIONS = Set.of(
            "lunes", "martes", "miercoles", "jueves", "viernes", "gratis", "menos", "antes", "despues",
            "ademas", "lejos", "dato", "datos", "lente", "lentes", "gafa", "gafas", "compra", "compras",
            "gasto", "gastos", "vacacion", "vacaciones", "celo", "celos", "bien", "bienes", "medio", "medios",
            "corte", "cortes", "rest", "rests", "good", "goods"
    );

    private RadarWordingResolver() {}

    public record Result(List<GroupBucket> groups, Set<String> joinedRoots) {}

    public static Result resolve(List<GroupBucket> baseline, Map<String, Set<String>> exclusions,
                                 Map<String, RadarTypes.PatternPreferenceSnapshot> states) {
        var joinedRoots = new HashSet<String>();
        var current = resolveConnectors(baseline, exclusions, states, joinedRoots);
        current = resolvePlurals(current, exclusions, states, joinedRoots);
        current = resolveFarePrefixes(current, exclusions, states, joinedRoots);
        if (joinedRoots.isEmpty()) return new Result(baseline, Set.of());
        return new Result(current, Set.copyOf(joinedRoots));
    }

    private static List<GroupBucket> resolveConnectors(List<GroupBucket> baseline, Map<String, Set<String>> exclusions,
                                                       Map<String, RadarTypes.PatternPreferenceSnapshot> states,
                                                       Set<String> joinedRoots) {
        var compact = new HashMap<String, GroupBucket>();
        var expanded = new HashMap<String, List<GroupBucket>>();
        for (var bucket : baseline) {
            if (!isEligible(bucket, joinedRoots, exclusions, states)) continue;
            var note = bucket.members().getFirst().normalizedNote();
            var match = SHORT_NOTE.matcher(note.baselineKey());
            if (!match.matches() || QUALIFIERS.contains(match.group(1)) || QUALIFIERS.contains(match.group(3))) continue;
            String key = match.group(1) + " " + match.group(3);
            if (match.group(2) == null) compact.put(key, bucket);
            else expanded.computeIfAbsent(key, ignored -> new ArrayList<>()).add(bucket);
        }

        var replacements = new HashMap<String, GroupBucket>();
        var absorbed = new HashSet<String>();
        for (var entry : compact.entrySet()) {
            // "A B" cannot disambiguate "A de B" from "A con B".
            var matches = expanded.get(entry.getKey());
            if (matches == null || matches.size() != 1) continue;
            var shortForm = entry.getValue();
            var longForm = matches.getFirst();
            if (!compatible(shortForm, longForm, true, false)) continue;
            mergePair(shortForm, longForm, states, replacements, absorbed, joinedRoots);
        }
        return apply(baseline, replacements, absorbed);
    }

    private static List<GroupBucket> resolvePlurals(List<GroupBucket> baseline, Map<String, Set<String>> exclusions,
                                                    Map<String, RadarTypes.PatternPreferenceSnapshot> states,
                                                    Set<String> joinedRoots) {
        var candidates = new ArrayList<GroupBucket>();
        for (var bucket : baseline) {
            if (!isEligible(bucket, joinedRoots, exclusions, states)) continue;
            var note = bucket.members().getFirst().normalizedNote();
            if (LITERAL_WORDS.matcher(note.baselineKey()).matches()) {
                candidates.add(bucket);
            }
        }
        if (candidates.size() < 2) return baseline;
        candidates.sort(Comparator.comparing(GroupBucket::patternId));

        var neighbors = new HashMap<String, List<GroupBucket>>();
        for (int i = 0; i < candidates.size(); i++) {
            var a = candidates.get(i);
            String[] tokensA = wordingTokens(a.members().getFirst().normalizedNote().exactKey());
            for (int j = i + 1; j < candidates.size(); j++) {
                var b = candidates.get(j);
                String[] tokensB = wordingTokens(b.members().getFirst().normalizedNote().exactKey());
                if (areExactPluralVariants(tokensA, tokensB) && compatible(a, b, false, false)) {
                    neighbors.computeIfAbsent(a.patternId(), ignored -> new ArrayList<>()).add(b);
                    neighbors.computeIfAbsent(b.patternId(), ignored -> new ArrayList<>()).add(a);
                }
            }
        }

        var replacements = new HashMap<String, GroupBucket>();
        var absorbed = new HashSet<String>();
        for (var a : candidates) {
            var listA = neighbors.get(a.patternId());
            if (listA == null || listA.size() != 1) continue;
            var b = listA.getFirst();
            var listB = neighbors.get(b.patternId());
            if (listB == null || listB.size() != 1 || a.patternId().compareTo(b.patternId()) >= 0) continue;
            // Treat the shorter (singular) form first for deterministic tie-breaking (ties keep longer).
            boolean aShorter = a.members().getFirst().normalizedNote().baselineKey().length()
                    <= b.members().getFirst().normalizedNote().baselineKey().length();
            mergePair(aShorter ? a : b, aShorter ? b : a, states, replacements, absorbed, joinedRoots);
        }
        return apply(baseline, replacements, absorbed);
    }

    private static List<GroupBucket> resolveFarePrefixes(List<GroupBucket> baseline, Map<String, Set<String>> exclusions,
                                                         Map<String, RadarTypes.PatternPreferenceSnapshot> states,
                                                         Set<String> joinedRoots) {
        var bare = new HashMap<String, GroupBucket>();
        var prefixed = new HashMap<String, List<GroupBucket>>();
        for (var bucket : baseline) {
            if (!isEligible(bucket, joinedRoots, exclusions, states)) continue;
            var note = bucket.members().getFirst().normalizedNote();
            var match = FARE_NOTE.matcher(note.baselineKey());
            if (!match.matches()) continue;
            String prefix = match.group(1);
            String noun = match.group(2);
            if (QUALIFIERS.contains(noun) || FARE_PREFIXES.contains(noun)
                    || SpendingTextNormalizer.isAccentSensitive(noun)) continue;
            Long catId = uniformCategoryId(bucket);
            if (catId == null) continue; // Fare prefix rule strictly requires a matching explicit category.
            String key = catId + ":" + noun;
            if (prefix == null) bare.put(key, bucket);
            else prefixed.computeIfAbsent(key, ignored -> new ArrayList<>()).add(bucket);
        }

        var replacements = new HashMap<String, GroupBucket>();
        var absorbed = new HashSet<String>();
        for (var entry : bare.entrySet()) {
            var matches = prefixed.get(entry.getKey());
            if (matches == null || matches.size() != 1) continue;
            var shortForm = entry.getValue();
            var longForm = matches.getFirst();
            if (!compatible(shortForm, longForm, false, true)) continue;
            mergePair(shortForm, longForm, states, replacements, absorbed, joinedRoots);
        }
        return apply(baseline, replacements, absorbed);
    }

    private static boolean isEligible(GroupBucket bucket, Set<String> joinedRoots,
                                      Map<String, Set<String>> exclusions,
                                      Map<String, RadarTypes.PatternPreferenceSnapshot> states) {
        if (bucket.evidenceType() != RadarTypes.EvidenceType.NOTE || !bucket.identityConfident()) return false;
        if (joinedRoots.contains(bucket.patternId()) || exclusions.containsKey(bucket.patternId())) return false;
        return !hasFeedback(states.get(bucket.patternId()));
    }

    private static void mergePair(GroupBucket shortForm, GroupBucket longForm,
                                  Map<String, RadarTypes.PatternPreferenceSnapshot> states,
                                  Map<String, GroupBucket> replacements, Set<String> absorbed,
                                  Set<String> joinedRoots) {
        var shortState = states.get(shortForm.patternId());
        var longState = states.get(longForm.patternId());
        if (hasFeedback(shortState) || hasFeedback(longState) || (shortState != null && longState != null)) return;

        boolean keepShort = shortState != null || (longState == null && shortForm.members().size() > longForm.members().size());
        var root = keepShort ? shortForm : longForm;
        var other = keepShort ? longForm : shortForm;
        var members = new ArrayList<>(root.members());
        members.addAll(other.members());
        replacements.put(root.patternId(), new GroupBucket(root.patternId(), root.canonicalIdentity(),
                root.evidenceType(), root.categoryId(), root.fallbackLabel(), true, List.copyOf(members)));
        absorbed.add(other.patternId());
        joinedRoots.add(root.patternId());
    }

    private static List<GroupBucket> apply(List<GroupBucket> baseline, Map<String, GroupBucket> replacements,
                                           Set<String> absorbed) {
        if (absorbed.isEmpty()) return baseline;
        return baseline.stream().filter(b -> !absorbed.contains(b.patternId()))
                .map(b -> replacements.getOrDefault(b.patternId(), b)).toList();
    }

    private static boolean areExactPluralVariants(String[] a, String[] b) {
        if (a.length != b.length || a.length == 0) return false;
        boolean anyPluralDiff = false;
        for (int i = 0; i < a.length; i++) {
            if (a[i].equals(b[i])) continue;
            if (!isExactSingularPluralPair(a[i], b[i])) return false;
            anyPluralDiff = true;
        }
        return anyPluralDiff;
    }

    private static boolean isExactSingularPluralPair(String first, String second) {
        String shorter = first.length() <= second.length() ? first : second;
        String longer = first.length() <= second.length() ? second : first;
        if (shorter.length() < 4 || shorter.equals(longer)) return false;
        if (PLURAL_EXCEPTIONS.contains(shorter) || PLURAL_EXCEPTIONS.contains(longer)
                || SpendingTextNormalizer.isAccentSensitive(shorter)
                || SpendingTextNormalizer.isAccentSensitive(longer)
                || QUALIFIERS.contains(shorter) || QUALIFIERS.contains(longer)) {
            return false;
        }
        char last = shorter.charAt(shorter.length() - 1);
        if ("aeiou".indexOf(last) >= 0) {
            return longer.equals(shorter + "s");
        }
        if (last == 'z') {
            return longer.equals(shorter.substring(0, shorter.length() - 1) + "ces");
        }
        if ("dnrljs".indexOf(last) >= 0) {
            return longer.equals(shorter + "es");
        }
        return false;
    }

    private static String[] wordingTokens(String exact) {
        String[] parts = exact.split(" ");
        for (int i = 0; i < parts.length; i++) {
            parts[i] = SpendingTextNormalizer.wordingToken(parts[i]);
        }
        return parts;
    }

    private static Long uniformCategoryId(GroupBucket bucket) {
        Long category = null;
        for (var row : bucket.members()) {
            Long id = row.expense().categoryId();
            if (id == null) return null;
            if (category != null && !category.equals(id)) return null;
            category = id;
        }
        return category;
    }

    private static boolean hasFeedback(RadarTypes.PatternPreferenceSnapshot state) {
        return state != null && (state.muted() || state.necessary());
    }

    private static boolean compatible(GroupBucket a, GroupBucket b, boolean checkEndpoints, boolean requireExplicitCategory) {
        var first = a.members().getFirst().normalizedNote();
        String endpoints = checkEndpoints ? endpoints(first.exactKey()) : null;
        Long category = null;
        for (var bucket : List.of(a, b)) {
            for (var row : bucket.members()) {
                var note = row.normalizedNote();
                // No local wording rule across quantities, punctuation, stripped references or service boundaries.
                if (note.packagedGoods() != first.packagedGoods() || note.deliveryService() != first.deliveryService()
                        || !note.displaySample().equalsIgnoreCase(note.exactKey())) return false;
                if (checkEndpoints && !endpoints.equals(endpoints(note.exactKey()))) return false;
                var id = row.expense().categoryId();
                if (id == null) {
                    if (requireExplicitCategory) return false;
                    continue;
                }
                if (category != null && !category.equals(id)) return false;
                category = id;
            }
        }
        return !requireExplicitCategory || category != null;
    }

    private static String endpoints(String exact) {
        return SpendingTextNormalizer.wordingToken(exact.substring(0, exact.indexOf(' '))) + " "
                + SpendingTextNormalizer.wordingToken(exact.substring(exact.lastIndexOf(' ') + 1));
    }
}
