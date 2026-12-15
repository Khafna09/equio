package com.equio.backend.insights.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Pure Stage 3 candidate retriever.
 * Combines character trigrams + normalized Levenshtein edit similarity with a bounded
 * non-lexical semantic exploration set so synonymous habits without shared characters
 * (e.g. "café" vs "latte") can still be presented to Stage 4 without quadratic blowup.
 */
public final class CandidateRetriever {
    private static final double MIN_LEXICAL_SCORE = 0.22;

    public RetrievalResult retrieve(
            VariantProfile target,
            List<GroupRepresentative> representatives,
            int maxLexicalCandidates,
            int maxSemanticCandidates,
            int rotationOffset
    ) {
        if (target == null || !target.normalized().usefulNote() || representatives == null || representatives.isEmpty()) {
            return new RetrievalResult(List.of(), 0);
        }

        List<ScoredCandidate> lexical = new ArrayList<>();
        List<GroupRepresentative> nonLexical = new ArrayList<>();

        for (GroupRepresentative rep : representatives) {
            if (rep.canonicalKey().equals(target.canonicalKey())) {
                continue;
            }
            double score = combinedLexicalSimilarity(
                    target.normalized().asciiFolded(),
                    rep.normalized().asciiFolded()
            );
            if (score >= MIN_LEXICAL_SCORE) {
                lexical.add(new ScoredCandidate(rep, score, CandidateSource.LEXICAL));
            } else {
                nonLexical.add(rep);
            }
        }

        lexical.sort(Comparator.comparingDouble(ScoredCandidate::lexicalScore).reversed()
                .thenComparing(c -> c.representative().groupId()));

        List<ScoredCandidate> selected = new ArrayList<>();
        Set<String> seenGroups = new LinkedHashSet<>();

        int lexicalCap = Math.max(0, maxLexicalCandidates);
        int lexicalTaken = Math.min(lexicalCap, lexical.size());
        for (int i = 0; i < lexicalTaken; i++) {
            ScoredCandidate candidate = lexical.get(i);
            selected.add(candidate);
            seenGroups.add(candidate.representative().groupId());
        }
        int skippedLexical = Math.max(0, lexical.size() - lexicalTaken);

        // Diverse semantic exploration for non-lexical variants (does not require matching category when optional).
        nonLexical.sort(Comparator.comparing(GroupRepresentative::groupId));
        int semanticCap = Math.max(0, maxSemanticCandidates);
        int semanticTaken = 0;
        if (semanticCap > 0 && !nonLexical.isEmpty()) {
            int size = nonLexical.size();
            int start = Math.floorMod(rotationOffset, size);
            for (int i = 0; i < size && semanticTaken < semanticCap; i++) {
                GroupRepresentative rep = nonLexical.get((start + i) % size);
                if (seenGroups.add(rep.groupId())) {
                    selected.add(new ScoredCandidate(rep, 0.0, CandidateSource.SEMANTIC_EXPLORATION));
                    semanticTaken++;
                }
            }
        }
        int skippedSemantic = Math.max(0, nonLexical.size() - semanticTaken);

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
        Set<String> setA = trigrams(a);
        Set<String> setB = trigrams(b);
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
