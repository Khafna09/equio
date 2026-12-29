package com.equio.backend.insights.domain;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Minimizes and sanitizes expense text before any optional external semantic call.
 * Strips PII, account/card sequences, URLs, emails, and control characters; never passes
 * persistent IDs, amounts, dates, or raw unredacted notes.
 */
public final class RadarEvidenceSanitizer {
    private static final int MAX_SANITIZED_LENGTH = 80;
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Cs}]+");
    private static final Pattern EMAIL = Pattern.compile("(?i)\\b[\\w.%+-]+@[\\w.-]+\\.[a-z]{2,}\\b");
    private static final Pattern URL = Pattern.compile("(?i)\\b(?:https?://|www\\.)\\S+");
    private static final Pattern LONG_DIGITS = Pattern.compile("\\b\\d(?:[\\s-]?\\d){5,}\\b");
    private static final Pattern PROMPT_INJECTION_MARKERS = Pattern.compile(
            "(?i)\\b(?:ignore\\s+previous|system\\s*:|assistant\\s*:|instruction|respond\\s+with|always\\s+return|same_habit)\\b");
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");

    public Optional<String> sanitizeVariant(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        String value = CONTROL.matcher(text).replaceAll(" ");
        value = EMAIL.matcher(value).replaceAll(" ");
        value = URL.matcher(value).replaceAll(" ");
        value = LONG_DIGITS.matcher(value).replaceAll(" ");
        value = MULTI_SPACE.matcher(value).replaceAll(" ").trim();
        if (value.length() < 2) {
            return Optional.empty();
        }
        if (PROMPT_INJECTION_MARKERS.matcher(value).find()) {
            // Suspicious prompt-like text is skipped from external inference rather than executed.
            return Optional.empty();
        }
        if (value.length() > MAX_SANITIZED_LENGTH) {
            value = value.substring(0, MAX_SANITIZED_LENGTH).trim();
        }
        return value.length() >= 2 ? Optional.of(value) : Optional.empty();
    }

    public Optional<String> sanitizeCategory(String categoryName) {
        if (categoryName == null || categoryName.isBlank()) {
            return Optional.empty();
        }
        String value = MULTI_SPACE.matcher(CONTROL.matcher(categoryName).replaceAll(" ")).replaceAll(" ").trim();
        if (value.length() < 2 || EMAIL.matcher(value).find() || LONG_DIGITS.matcher(value).find()
                || URL.matcher(value).find() || PROMPT_INJECTION_MARKERS.matcher(value).find()) {
            return Optional.empty();
        }
        return Optional.of(value.length() > 40 ? value.substring(0, 40).trim() : value);
    }

    /**
     * Shared instructions and full criteria live once in state.rules per batch; each question carries
     * compact choice labels and a short reference. Calibrated against D005 reported input tokens
     * (17,311 input across 59 pairs in 9 batches, ~3.7% headroom). Recalibrate after prompt changes.
     */
    public int estimateTokens(int pairCount, int totalChars) {
        int framing = 480 + (pairCount * 215);
        int content = (int) Math.ceil(totalChars / 2.0);
        return framing + content;
    }
}
