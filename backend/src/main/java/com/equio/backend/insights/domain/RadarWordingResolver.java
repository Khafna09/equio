package com.equio.backend.insights.domain;

import com.equio.backend.insights.domain.SpendingPatternAnalyzer.GroupBucket;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Resolve an omitted connector, not synonyms. Keep the original pattern and variant IDs for feedback. */
public final class RadarWordingResolver {
    private static final Pattern SHORT_NOTE = Pattern.compile("(\\p{L}{3,}) (?:(de|con|of|with) )?(\\p{L}{3,})");
    private static final Set<String> QUALIFIERS = Set.of("sin", "para", "not", "without", "menos", "con", "with");

    private RadarWordingResolver() {}

    public record Result(List<GroupBucket> groups, Set<String> joinedRoots) {}

    public static Result resolve(List<GroupBucket> baseline, Map<String, Set<String>> exclusions,
                                 Map<String, RadarTypes.PatternPreferenceSnapshot> states) {
        var compact = new HashMap<String, GroupBucket>();
        var expanded = new HashMap<String, List<GroupBucket>>();
        for (var bucket : baseline) {
            if (bucket.evidenceType() != RadarTypes.EvidenceType.NOTE || !bucket.identityConfident()) continue;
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
            if (!compatible(shortForm, longForm) || exclusions.containsKey(shortForm.patternId())
                    || exclusions.containsKey(longForm.patternId())) continue;
            var shortState = states.get(shortForm.patternId());
            var longState = states.get(longForm.patternId());
            if (hasFeedback(shortState) || hasFeedback(longState) || (shortState != null && longState != null)) continue;

            boolean keepShort = shortState != null || (longState == null && shortForm.members().size() > longForm.members().size());
            var root = keepShort ? shortForm : longForm;
            var other = keepShort ? longForm : shortForm;
            var members = new ArrayList<>(root.members());
            members.addAll(other.members());
            replacements.put(root.patternId(), new GroupBucket(root.patternId(), root.canonicalIdentity(),
                    root.evidenceType(), root.categoryId(), root.fallbackLabel(), true, List.copyOf(members)));
            absorbed.add(other.patternId());
        }
        if (absorbed.isEmpty()) return new Result(baseline, Set.of());
        return new Result(baseline.stream().filter(b -> !absorbed.contains(b.patternId()))
                .map(b -> replacements.getOrDefault(b.patternId(), b)).toList(), Set.copyOf(replacements.keySet()));
    }

    private static boolean hasFeedback(RadarTypes.PatternPreferenceSnapshot state) {
        return state != null && (state.muted() || state.necessary());
    }

    private static boolean compatible(GroupBucket a, GroupBucket b) {
        var first = a.members().getFirst().normalizedNote();
        String endpoints = endpoints(first.exactKey());
        Long category = null;
        for (var bucket : List.of(a, b)) {
            for (var row : bucket.members()) {
                var note = row.normalizedNote();
                // No connector rule across quantities, punctuation, stripped references or service boundaries.
                if (note.packagedGoods() != first.packagedGoods() || note.deliveryService() != first.deliveryService()
                        || !note.displaySample().equalsIgnoreCase(note.exactKey())
                        || !endpoints.equals(endpoints(note.exactKey()))) return false;
                var id = row.expense().categoryId();
                if (id == null) continue;
                if (category != null && !category.equals(id)) return false;
                category = id;
            }
        }
        return true;
    }

    private static String endpoints(String exact) {
        return SpendingTextNormalizer.wordingToken(exact.substring(0, exact.indexOf(' '))) + " "
                + SpendingTextNormalizer.wordingToken(exact.substring(exact.lastIndexOf(' ') + 1));
    }
}
