package com.equio.backend.insights.dto;

import com.equio.backend.insights.domain.RadarTypes;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public final class RadarDtos {
    private RadarDtos() {
    }

    public record RadarPreferencesResponse(
            RadarTypes.RadarFrequency frequency,
            String timezone,
            String profileCurrency,
            BigDecimal maxAmount,
            String maxAmountCurrency,
            boolean limitCurrencyMismatch,
            boolean jevAvailable,
            boolean jevConsentEnabled,
            Instant nextRunAt,
            LocalDate nextLogicalDate,
            long version
    ) {
    }

    public record UpdateRadarPreferencesRequest(
            RadarTypes.RadarFrequency frequency,
            @Size(min = 3, max = 64)
            @Pattern(regexp = "^[A-Za-z0-9_+\\-/]+$")
            String timezone,
            @Positive
            @Digits(integer = 10, fraction = 2)
            BigDecimal maxAmount,
            @Pattern(regexp = "^[A-Z]{3}$")
            String maxAmountCurrency,
            Boolean clearMaxAmount,
            Boolean jevConsentEnabled,
            Long expectedVersion
    ) {
    }

    public record NotificationSummaryResponse(
            UUID id,
            LocalDate logicalPeriodDate,
            LocalDate windowStart,
            LocalDate windowEnd,
            String patternId,
            RadarTypes.EvidenceType evidenceType,
            String displayLabel,
            int includedCount,
            BigDecimal includedSubtotal,
            int totalCount,
            BigDecimal totalAmount,
            String currency,
            BigDecimal limitAmount,
            RadarTypes.LimitSource limitSource,
            RadarTypes.NotificationStatus status,
            Instant readAt,
            Instant createdAt,
            long version
    ) {
    }

    public record NotificationPageResponse(
            List<NotificationSummaryResponse> items,
            long unreadCount,
            String nextCursor
    ) {
    }

    public record ComparisonResponse(
            BigDecimal delta,
            BigDecimal previousSubtotal,
            LocalDate previousPeriodStart,
            LocalDate previousPeriodEnd
    ) {
    }

    public record NotificationMovementRowResponse(
            long movementId,
            String memberId,
            LocalDateTime date,
            BigDecimal amount,
            String description,
            String categoryName,
            boolean included,
            RadarTypes.ItemInclusionReason reason,
            boolean canExcludeByVariant,
            boolean canExcludeIndividually
    ) {
    }

    public record NotificationDetailResponse(
            UUID id,
            LocalDate logicalPeriodDate,
            LocalDate windowStart,
            LocalDate windowEnd,
            String patternId,
            RadarTypes.EvidenceType evidenceType,
            String displayLabel,
            String currency,
            BigDecimal limitAmount,
            RadarTypes.LimitSource limitSource,
            int includedCount,
            BigDecimal includedSubtotal,
            int totalCount,
            BigDecimal totalAmount,
            int distinctDates,
            int spanDays,
            ComparisonResponse comparison,
            BigDecimal annualScenario,
            RadarTypes.NotificationStatus status,
            Instant readAt,
            boolean muted,
            boolean necessary,
            long version,
            int page,
            int size,
            boolean hasMoreItems,
            List<NotificationMovementRowResponse> items
    ) {
    }

    public record MarkReadResponse(UUID id, Instant readAt) {
    }

    public record PatternPreferenceItemResponse(
            String patternId,
            RadarTypes.EvidenceType evidenceType,
            String displayLabel,
            boolean labelAvailable,
            Instant updatedAt,
            long version
    ) {
    }

    public record ExclusionPreferenceItemResponse(
            String patternId,
            String patternLabel,
            String memberId,
            RadarTypes.ExclusionScope scope,
            String memberLabel,
            boolean labelAvailable,
            Instant createdAt
    ) {
    }

    public record PatternPreferencesListResponse(
            List<PatternPreferenceItemResponse> muted,
            List<PatternPreferenceItemResponse> necessary,
            List<ExclusionPreferenceItemResponse> exclusions
    ) {
    }

    public record PatternActionRequest(
            Long expectedVersion
    ) {
    }

    public record PatternActionResponse(
            String patternId,
            boolean active,
            long version
    ) {
    }

    public record ExclusionActionResponse(
            String patternId,
            String memberId,
            RadarTypes.ExclusionScope scope,
            boolean excluded
    ) {
    }
}
