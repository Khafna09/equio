package com.equio.backend.emailintake.domain;

import java.time.Duration;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.regex.Pattern;

import static com.equio.backend.emailintake.domain.ExpenseDraft.EvidenceKind.BANK;

public final class EmailDuplicateEvidence {
    private static final Set<String> DOLLAR_SYMBOL_CURRENCIES = Set.of("USD", "MXN", "COP", "CLP", "ARS");
    private static final Pattern CHANNEL_SUFFIX = Pattern.compile("(?:mail|online|web)$");
    private static final Duration TIME_TOLERANCE = Duration.ofMinutes(2);

    public enum Kind { NONE, EXACT_FIELDS, TENTATIVE }

    private EmailDuplicateEvidence() {}

    public static boolean eligible(ExpenseDraft draft) {
        return draft.status() == ExpenseDraft.Status.PENDING && draft.evidenceKind() != null
                && draft.operationDate() != null && draft.comparisonAmount() != null && draft.description() != null;
    }

    public static Kind compare(ExpenseDraft first, ExpenseDraft second) {
        if (!eligible(first) || !eligible(second) || first.evidenceKind() == second.evidenceKind()
                || !first.operationDate().equals(second.operationDate())
                || first.comparisonAmount().compareTo(second.comparisonAmount()) != 0
                || !compatibleTimes(first, second)) return Kind.NONE;

        ExpenseDraft bank = first.evidenceKind() == BANK ? first : second;
        ExpenseDraft receipt = bank == first ? second : first;
        if (receipt.currency() == null) return Kind.NONE;
        boolean confirmedCurrency = receipt.currency().equals(bank.currency());
        if (!confirmedCurrency && (bank.currency() != null || bank.dollarAmountHint() == null
                || !DOLLAR_SYMBOL_CURRENCIES.contains(receipt.currency()))) return Kind.NONE;

        String bankKey = merchantKey(bank.description());
        String receiptKey = merchantKey(receipt.description());
        boolean exact = bankKey.length() >= 4 && bankKey.equals(receiptKey);
        if (confirmedCurrency && exact) return Kind.EXACT_FIELDS;

        // Documented statement descriptors can append channel text. Do not use arbitrary prefix similarity.
        boolean channelVariant = receiptKey.codePoints().filter(Character::isLetter).count() >= 6
                && receiptKey.equals(CHANNEL_SUFFIX.matcher(bankKey).replaceFirst(""));
        if (bank.occurredAt() == null && receipt.occurredAt() == null) return Kind.NONE;
        return exact || channelVariant ? Kind.TENTATIVE : Kind.NONE;
    }

    private static boolean compatibleTimes(ExpenseDraft first, ExpenseDraft second) {
        if (first.occurredAt() == null || second.occurredAt() == null) return true;
        var delta = first.originalTimeOffset() != null && second.originalTimeOffset() != null
                ? Duration.between(first.occurredAt().toInstant(ZoneOffset.of(first.originalTimeOffset())),
                                   second.occurredAt().toInstant(ZoneOffset.of(second.originalTimeOffset())))
                : Duration.between(first.occurredAt(), second.occurredAt());
        return delta.abs().compareTo(TIME_TOLERANCE) <= 0;
    }

    private static String merchantKey(String name) {
        return BankEmailEvidence.normalize(name).replaceAll("[^\\p{L}\\p{N}]", "");
    }
}
