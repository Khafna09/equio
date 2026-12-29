package com.equio.backend.insights.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;
import java.util.regex.Pattern;

/**
 * Pure Stage 3 candidate retriever.
 * Precompute lexical features once per distinct note in this evaluation. Only the
 * shortlist is capped: comparing with earlier representatives is still quadratic.
 */
public final class CandidateRetriever {
    private static final double MIN_LEXICAL_SCORE = 0.22;
    private static final Pattern WORD = Pattern.compile("\\p{L}{3,}");
    private static final Pattern DIMINUTIVE = Pattern.compile("(?:cit|it)(?:a|o)s?$");
    private static final Set<String> INVARIANT_S = Set.of(
            "lunes", "martes", "miercoles", "jueves", "viernes", "gratis", "menos", "antes", "despues",
            "ademas", "lejos", "pais", "plus", "seis", "tres", "gas", "mes", "bus"
    );
    private final Map<String, Features> features = new HashMap<>();
    private final Map<String, Integer> frequency = new HashMap<>();

    public CandidateRetriever() {
        this(List.of());
    }

    public CandidateRetriever(List<String> notes) {
        for (String note : notes) {
            if (features.containsKey(note)) continue;
            Features entry = Features.of(note);
            features.put(note, entry);
            for (String word : entry.words()) frequency.merge(word, 1, Integer::sum);
        }
    }

    // Hints only: never use a stem as a pattern ID, merge decision or display label.
    private record Features(String text, Set<String> grams, Set<String> words) {
        static Features of(String text) {
            var words = new HashSet<String>();
            var matcher = WORD.matcher(text);
            while (matcher.find()) {
                String word = matcher.group();
                String stem = word;
                // In Spanish/English, plural inflection sits outside diminutives (root + diminutive + plural).
                if (stem.length() >= 4 && !INVARIANT_S.contains(stem)) {
                    if (stem.length() >= 5 && stem.endsWith("ces")) {
                        stem = stem.substring(0, stem.length() - 3) + "z";
                    } else if (stem.length() >= 5 && stem.endsWith("es")
                            && "dnrljyzs".indexOf(stem.charAt(stem.length() - 3)) >= 0) {
                        stem = stem.substring(0, stem.length() - 2);
                    } else if (stem.endsWith("s") && !stem.endsWith("ss")) {
                        stem = stem.substring(0, stem.length() - 1);
                    }
                }
                String withoutDim = DIMINUTIVE.matcher(stem).replaceFirst("");
                if (withoutDim.length() >= 3) stem = withoutDim;
                // Track terminal vowels consistently across inflected forms.
                if (stem.length() >= 5 && "aeo".indexOf(stem.charAt(stem.length() - 1)) >= 0) {
                    stem = stem.substring(0, stem.length() - 1);
                }
                words.add(stem);
            }
            return new Features(text, trigrams(text), words);
        }
    }

    private Features describe(String text) {
        Features entry = features.get(text);
        return entry != null ? entry : Features.of(text);
    }

    private double similarity(Features a, Features b) {
        double overlap = jaccard(a.grams(), b.grams());
        // Don't allocate an edit-distance matrix row for unrelated strings.
        double whole = overlap == 0 ? 0 : 0.55 * overlap + 0.45 * normalizedEditSimilarity(a.text(), b.text());
        double support = 0;
        int shared = 0;
        for (String word : a.words()) {
            if (!b.words().contains(word)) continue;
            // A rare item name is more informative than a term repeated across many notes.
            int occurrences = frequency.getOrDefault(word, 1);
            double specificity = Math.sqrt(3.0 / Math.max(3, occurrences));
            if (word.length() == 3) specificity *= 0.72;
            support = Math.max(support, specificity);
            shared++;
        }
        if (shared == 0) return whole;
        double coverage = 2.0 * shared / (a.words().size() + b.words().size());
        return Math.max(whole, support * (0.40 + 0.40 * coverage) + 0.15 * whole);
    }

    public RetrievalResult retrieve(
            VariantProfile target,
            List<GroupRepresentative> representatives,
            int maxLexicalCandidates,
            int maxSemanticCandidates,
            int rotationOffset
    ) {
        return retrieve(target, representatives, maxLexicalCandidates, maxSemanticCandidates, rotationOffset, rep -> 0);
    }

    public RetrievalResult retrieve(
            VariantProfile target, List<GroupRepresentative> representatives,
            int maxLexicalCandidates, int maxSemanticCandidates, int rotationOffset,
            ToDoubleFunction<GroupRepresentative> localDistance
    ) {
        return retrieve(target, representatives, maxLexicalCandidates, maxSemanticCandidates, rotationOffset,
                localDistance, Set.of());
    }

    public RetrievalResult retrieve(
            VariantProfile target, List<GroupRepresentative> representatives,
            int maxLexicalCandidates, int maxSemanticCandidates, int rotationOffset,
            ToDoubleFunction<GroupRepresentative> localDistance, Set<String> lexicalOnlyGroups
    ) {
        if (target == null || !target.normalized().usefulNote() || representatives == null || representatives.isEmpty()) {
            return new RetrievalResult(List.of(), 0);
        }

        List<ScoredCandidate> lexical = new ArrayList<>();
        List<GroupRepresentative> nonLexical = new ArrayList<>();
        var source = describe(target.normalized().asciiFolded());

        for (GroupRepresentative rep : representatives) {
            if (rep.canonicalKey().equals(target.canonicalKey())) {
                continue;
            }
            double score = similarity(source, describe(rep.normalized().asciiFolded()));
            if (score >= MIN_LEXICAL_SCORE) {
                lexical.add(new ScoredCandidate(rep, score, CandidateSource.LEXICAL));
            } else if (!lexicalOnlyGroups.contains(rep.groupId())) {
                nonLexical.add(rep);
            }
        }

        lexical.sort(Comparator.comparingDouble(ScoredCandidate::lexicalScore).reversed()
                .thenComparing(c -> c.representative().groupId()));

        List<ScoredCandidate> selected = new ArrayList<>();

        int lexicalCap = Math.max(0, maxLexicalCandidates);
        int lexicalTaken = Math.min(lexicalCap, lexical.size());
        for (int i = 0; i < lexicalTaken; i++) {
            ScoredCandidate candidate = lexical.get(i);
            selected.add(candidate);
        }
        int skippedLexical = Math.max(0, lexical.size() - lexicalTaken);

        // Diverse semantic exploration for non-lexical variants (does not require matching category when optional).
        nonLexical.sort(Comparator.comparingDouble(localDistance)
                .thenComparing(GroupRepresentative::groupId));
        int semanticCap = Math.max(0, maxSemanticCandidates);
        int skippedSemantic = Math.max(0, nonLexical.size() - semanticCap);
        for (int i = 0; i < Math.min(semanticCap, nonLexical.size()); i++) {
            // Keep one rotating slot to explore unrelated-looking synonyms.
            int index = i > 0 && i == semanticCap - 1
                    ? i + Math.floorMod(rotationOffset, nonLexical.size() - i) : i;
            selected.add(new ScoredCandidate(nonLexical.get(index), 0.0, CandidateSource.SEMANTIC_EXPLORATION));
        }
        return new RetrievalResult(selected, skippedLexical + skippedSemantic);
    }

    public static double combinedLexicalSimilarity(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) {
            return 0.0;
        }
        if (a.equals(b)) {
            return 1.0;
        }
        double trigram = trigramJaccard(a, b);
        double edit = normalizedEditSimilarity(a, b);
        return (trigram * 0.55) + (edit * 0.45);
    }

    public static double trigramJaccard(String a, String b) {
        return jaccard(trigrams(a), trigrams(b));
    }

    private static double jaccard(Set<String> setA, Set<String> setB) {
        if (setA.isEmpty() || setB.isEmpty()) {
            return 0.0;
        }
        int intersection = 0;
        for (String gram : setA) {
            if (setB.contains(gram)) {
                intersection++;
            }
        }
        int union = setA.size() + setB.size() - intersection;
        return union == 0 ? 0.0 : (double) intersection / union;
    }

    public static double normalizedEditSimilarity(String a, String b) {
        int maxLen = Math.max(a.length(), b.length());
        if (maxLen == 0) {
            return 1.0;
        }
        int distance = levenshtein(a, b);
        return Math.max(0.0, 1.0 - ((double) distance / maxLen));
    }

    private static Set<String> trigrams(String input) {
        String padded = "  " + input + " ";
        Set<String> result = new HashSet<>();
        for (int i = 0; i <= padded.length() - 3; i++) {
            result.add(padded.substring(i, i + 3));
        }
        return result;
    }

    private static int levenshtein(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] curr = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            curr[0] = i;
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= b.length(); j++) {
                int cost = ca == b.charAt(j - 1) ? 0 : 1;
                curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev;
            prev = curr;
            curr = tmp;
        }
        return prev[b.length()];
    }

    public enum CandidateSource {
        LEXICAL, SEMANTIC_EXPLORATION
    }

    public record VariantProfile(
            String canonicalKey,
            String variantMemberId,
            SpendingTextNormalizer.NormalizedNote normalized,
            Long categoryId,
            String categoryName
    ) {
    }

    public record GroupRepresentative(
            String groupId,
            String canonicalKey,
            SpendingTextNormalizer.NormalizedNote normalized,
            Long categoryId,
            String categoryName,
            List<String> representativeExamples
    ) {
    }

    public record ScoredCandidate(
            GroupRepresentative representative,
            double lexicalScore,
            CandidateSource source
    ) {
    }

    public record RetrievalResult(
            List<ScoredCandidate> candidates,
            int skippedPairs
    ) {
    }
}
