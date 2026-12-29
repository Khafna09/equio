package com.equio.backend.insights.services;

import com.equio.backend.insights.config.RadarProperties;
import com.equio.backend.insights.domain.RadarCadenceCalculator;
import com.equio.backend.insights.domain.RadarTypes;
import com.equio.backend.insights.dto.RadarDtos;
import com.equio.backend.insights.infrastructure.RadarMetrics;
import com.equio.backend.insights.repositories.SpendingRadarRepository;
import com.equio.backend.shared.exceptions.BusinessConflictException;
import com.equio.backend.shared.exceptions.ResourceNotFoundException;
import com.equio.backend.shared.security.FinancialConcurrencyGuard;
import com.equio.backend.shared.security.RlsContext;
import com.equio.backend.transactions.services.CategoryLookupService;
import com.equio.backend.transactions.services.MovementQueryService;
import com.equio.backend.users.services.ProfilePreferencesService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class SpendingRadarService {
    private static final String DEFAULT_TIMEZONE = "UTC";

    private final SpendingRadarRepository repository;
    private final RadarAccessPolicy accessPolicy;
    private final ProfilePreferencesService profilePreferencesService;
    private final MovementQueryService movementQueryService;
    private final CategoryLookupService categoryLookupService;
    private final RadarInvalidationListener invalidationListener;
    private final RadarProperties properties;
    private final RadarMetrics metrics;
    private final RlsContext rls;
    private final FinancialConcurrencyGuard concurrencyGuard;
    private final Clock clock;
    private final RadarCadenceCalculator cadenceCalculator = new RadarCadenceCalculator();

    public SpendingRadarService(
            SpendingRadarRepository repository,
            RadarAccessPolicy accessPolicy,
            ProfilePreferencesService profilePreferencesService,
            MovementQueryService movementQueryService,
            CategoryLookupService categoryLookupService,
            RadarInvalidationListener invalidationListener,
            RadarProperties properties,
            RadarMetrics metrics,
            RlsContext rls,
            FinancialConcurrencyGuard concurrencyGuard,
            Clock clock
    ) {
        this.repository = repository;
        this.accessPolicy = accessPolicy;
        this.profilePreferencesService = profilePreferencesService;
        this.movementQueryService = movementQueryService;
        this.categoryLookupService = categoryLookupService;
        this.invalidationListener = invalidationListener;
        this.properties = properties;
        this.metrics = metrics;
        this.rls = rls;
        this.concurrencyGuard = concurrencyGuard;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public RadarDtos.RadarPreferencesResponse getPreferences(long userId) {
        accessPolicy.requireAllowed(userId);
        rls.setUserId(userId);
        String profileCurrency = profilePreferencesService.findPreferences(userId).currency();
        Optional<SpendingRadarRepository.PreferencesRow> existing = repository.findPreferences(userId);
        if (existing.isEmpty()) {
            return new RadarDtos.RadarPreferencesResponse(
                    RadarTypes.RadarFrequency.DISABLED,
                    "",
                    profileCurrency,
                    null,
                    null,
                    false,
                    properties.isJevConfigured(),
                    false,
                    null,
                    null,
                    0L
            );
        }
        return toPreferencesResponse(existing.get(), profileCurrency);
    }

    @Transactional
    public RadarDtos.RadarPreferencesResponse updatePreferences(
            long userId,
            RadarDtos.UpdateRadarPreferencesRequest request
    ) {
        accessPolicy.requireAllowed(userId);
        concurrencyGuard.lock(userId);
        rls.setUserId(userId);
        Instant now = clock.instant();
        String profileCurrency = profilePreferencesService.findPreferences(userId).currency();

        Optional<SpendingRadarRepository.PreferencesRow> existingOpt = repository.findPreferences(userId);
        boolean isNew = existingOpt.isEmpty();

        if (!isNew && request.expectedVersion() != null
                && !request.expectedVersion().equals(existingOpt.get().version())) {
            throw new BusinessConflictException("RADAR_PREFERENCES_STALE",
                    "Preferences were modified in another session. Refresh and try again.");
        }

        RadarTypes.RadarFrequency frequency = request.frequency() != null
                ? request.frequency()
                : (isNew ? RadarTypes.RadarFrequency.DISABLED : existingOpt.get().frequency());

        String rawTimezone = request.timezone() != null
                ? request.timezone()
                : (isNew ? null : existingOpt.get().timezone());

        ZoneId validatedZone;
        if (frequency != RadarTypes.RadarFrequency.DISABLED) {
            validatedZone = cadenceCalculator.requireValidIanaZone(rawTimezone);
        } else if (rawTimezone != null && !rawTimezone.isBlank()) {
            validatedZone = cadenceCalculator.requireValidIanaZone(rawTimezone);
        } else {
            validatedZone = ZoneId.of(DEFAULT_TIMEZONE);
        }

        BigDecimal maxAmount = isNew ? null : existingOpt.get().maxAmount();
        String maxAmountCurrency = isNew ? null : existingOpt.get().maxAmountCurrency();
        if (Boolean.TRUE.equals(request.clearMaxAmount())) {
            maxAmount = null;
            maxAmountCurrency = null;
        } else if (request.maxAmount() != null) {
            String unit = request.maxAmountCurrency() != null ? request.maxAmountCurrency() : profileCurrency;
            if (unit == null || !unit.matches("^[A-Z]{3}$")) {
                throw new IllegalArgumentException("A valid 3-letter currency code is required for maxAmount.");
            }
            maxAmount = request.maxAmount().setScale(2, RoundingMode.HALF_UP);
            maxAmountCurrency = unit;
        } else if (request.maxAmountCurrency() != null && maxAmount == null) {
            throw new IllegalArgumentException("maxAmountCurrency cannot be set without maxAmount.");
        }

        boolean jevConsent = request.jevConsentEnabled() != null
                ? request.jevConsentEnabled()
                : (!isNew && existingOpt.get().jevConsentEnabled());
        Instant jevConsentUpdatedAt = (request.jevConsentEnabled() != null
                && (isNew || request.jevConsentEnabled() != existingOpt.get().jevConsentEnabled()))
                ? now
                : (isNew ? null : existingOpt.get().jevConsentUpdatedAt());

        // Recalculate next schedule on enable or frequency/timezone change; never replay past periods.
        boolean scheduleChanged = isNew
                || frequency != existingOpt.get().frequency()
                || !validatedZone.getId().equals(existingOpt.get().timezone());

        RadarCadenceCalculator.ScheduleSlot slot;
        if (frequency == RadarTypes.RadarFrequency.DISABLED) {
            slot = RadarCadenceCalculator.ScheduleSlot.disabled();
        } else if (scheduleChanged || existingOpt.get().nextRunAt() == null) {
            slot = cadenceCalculator.scheduleNextFromNow(
                    frequency,
                    validatedZone,
                    isNew ? null : existingOpt.get().anchorDate(),
                    now
            );
        } else {
            slot = new RadarCadenceCalculator.ScheduleSlot(
                    existingOpt.get().anchorDate(),
                    existingOpt.get().nextLogicalDate(),
                    existingOpt.get().nextRunAt()
            );
        }

        SpendingRadarRepository.PreferencesRow toSave = new SpendingRadarRepository.PreferencesRow(
                userId,
                frequency,
                validatedZone.getId(),
                slot.anchorDate(),
                maxAmount,
                maxAmountCurrency,
                jevConsent,
                jevConsentUpdatedAt,
                slot.nextRunAt(),
                slot.nextLogicalDate(),
                isNew ? null : existingOpt.get().lastEvaluatedAt(),
                isNew ? 0L : existingOpt.get().version()
        );

        SpendingRadarRepository.PreferencesRow saved;
        if (isNew) {
            saved = repository.insertPreferences(toSave, now);
        } else {
            boolean updated = repository.updatePreferencesOptimistic(toSave, existingOpt.get().version(), now);
            if (!updated) {
                throw new BusinessConflictException("RADAR_PREFERENCES_STALE",
                        "Preferences were modified in another session. Refresh and try again.");
            }
            saved = repository.findPreferences(userId).orElseThrow();
        }

        // Sync minimal scheduler pointer table atomically (canceling any active lease when disabled!).
        boolean active = saved.frequency() != RadarTypes.RadarFrequency.DISABLED;
        repository.upsertScheduleIndex(userId, active, saved.nextRunAt());
        metrics.recordUserAction(active ? "PREFERENCES_UPDATED" : "RADAR_DISABLED");
        return toPreferencesResponse(saved, profileCurrency);
    }

    @Transactional(readOnly = true)
    public RadarDtos.NotificationPageResponse listNotifications(long userId, String cursor, int limit) {
        accessPolicy.requireAllowed(userId);
        if (limit < 1 || limit > 50) {
            throw new IllegalArgumentException("limit must be between 1 and 50");
        }
        rls.setUserId(userId);

        CursorParts parsedCursor = parseCursor(cursor);
        List<SpendingRadarRepository.NotificationRow> rows = repository.findNotificationsPage(
                userId,
                parsedCursor != null ? parsedCursor.createdAt() : null,
                parsedCursor != null ? parsedCursor.id() : null,
                limit + 1
        );

        boolean hasMore = rows.size() > limit;
        List<SpendingRadarRepository.NotificationRow> pageRows = hasMore ? rows.subList(0, limit) : rows;
        long unreadCount = repository.countUnreadNotifications(userId);

        Map<UUID, String> liveLabels = resolveNotificationLabels(userId, pageRows);
        List<RadarDtos.NotificationSummaryResponse> items = pageRows.stream()
                .map(row -> new RadarDtos.NotificationSummaryResponse(
                        row.id(),
                        row.logicalPeriodDate(),
                        row.windowStart(),
                        row.windowEnd(),
                        row.patternId(),
                        row.evidenceType(),
                        liveLabels.getOrDefault(row.id(), ""),
                        row.includedCount(),
                        row.includedSubtotal(),
                        row.totalCount(),
                        row.totalAmount(),
                        row.currency(),
                        row.limitAmount(),
                        row.limitSource(),
                        row.status(),
                        row.readAt(),
                        row.createdAt(),
                        row.version()
                ))
                .toList();

        String nextCursor = hasMore
                ? encodeCursor(pageRows.getLast().createdAt(), pageRows.getLast().id())
                : null;

        return new RadarDtos.NotificationPageResponse(items, unreadCount, nextCursor);
    }

    @Transactional(readOnly = true)
    public RadarDtos.NotificationDetailResponse getNotificationDetail(long userId, UUID notificationId, int page, int size) {
        accessPolicy.requireAllowed(userId);
        if (page < 0 || size < 1 || size > 100) {
            throw new IllegalArgumentException("Invalid pagination parameters");
        }
        rls.setUserId(userId);

        SpendingRadarRepository.NotificationRow row = repository.findNotificationById(userId, notificationId)
                .orElseThrow(() -> new ResourceNotFoundException("Radar notification"));

        int offset = page * size;
        List<SpendingRadarRepository.NotificationItemRow> itemRows =
                repository.findNotificationItemsPage(userId, notificationId, offset, size + 1);
        boolean hasMoreItems = itemRows.size() > size;
        List<SpendingRadarRepository.NotificationItemRow> pageItems = hasMoreItems ? itemRows.subList(0, size) : itemRows;

        List<Long> movementIds = pageItems.stream().map(SpendingRadarRepository.NotificationItemRow::movementId).toList();
        Map<Long, MovementQueryService.RadarExpenseRow> liveMovements =
                movementQueryService.findRadarMovementsByIds(userId, movementIds);

        // Count variant member occurrences on page to tell UI whether point-exclusion is needed for identical text
        Map<String, Integer> memberIdCounts = new HashMap<>();
        for (SpendingRadarRepository.NotificationItemRow item : pageItems) {
            memberIdCounts.merge(item.memberId(), 1, Integer::sum);
        }

        List<RadarDtos.NotificationMovementRowResponse> movementResponses = new ArrayList<>();
        for (SpendingRadarRepository.NotificationItemRow item : pageItems) {
            MovementQueryService.RadarExpenseRow live = liveMovements.get(item.movementId());
            String liveDesc = live != null ? live.description() : null;
            String liveCat = live != null ? live.categoryName() : null;
            boolean isVariantMember = item.memberId().startsWith("v1_");
            movementResponses.add(new RadarDtos.NotificationMovementRowResponse(
                    item.movementId(),
                    item.memberId(),
                    item.movementDate(),
                    item.movementAmount(),
                    liveDesc,
                    liveCat,
                    item.included(),
                    item.reason(),
                    isVariantMember,
                    true // point exclusion ("mov_<id>") always available when user wants to separate a single item
            ));
        }

        Optional<SpendingRadarRepository.PatternStateRow> patternState =
                repository.findPatternState(userId, row.patternId());
        String displayLabel = resolveNotificationLabels(userId, List.of(row)).getOrDefault(row.id(), "");

        RadarDtos.ComparisonResponse comparison = (row.comparisonDelta() != null && row.comparisonPreviousSubtotal() != null)
                ? new RadarDtos.ComparisonResponse(
                        row.comparisonDelta(),
                        row.comparisonPreviousSubtotal(),
                        row.comparisonPeriodStart(),
                        row.comparisonPeriodEnd())
                : null;

        BigDecimal roundedAnnual = row.annualScenario() != null
                ? row.annualScenario().setScale(2, RoundingMode.HALF_UP)
                : null;

        return new RadarDtos.NotificationDetailResponse(
                row.id(),
                row.logicalPeriodDate(),
                row.windowStart(),
                row.windowEnd(),
                row.patternId(),
                row.evidenceType(),
                displayLabel,
                row.currency(),
                row.limitAmount(),
                row.limitSource(),
                row.includedCount(),
                row.includedSubtotal(),
                row.totalCount(),
                row.totalAmount(),
                row.distinctDates(),
                row.spanDays(),
                comparison,
                roundedAnnual,
                row.status(),
                row.readAt(),
                patternState.map(SpendingRadarRepository.PatternStateRow::muted).orElse(false),
                patternState.map(SpendingRadarRepository.PatternStateRow::necessary).orElse(false),
                row.version(),
                page,
                size,
                hasMoreItems,
                movementResponses
        );
    }

    @Transactional
    public RadarDtos.MarkReadResponse markNotificationRead(long userId, UUID notificationId) {
        accessPolicy.requireAllowed(userId);
        rls.setUserId(userId);
        Instant readAt = repository.markNotificationReadIdempotent(userId, notificationId, clock.instant())
                .orElseThrow(() -> new ResourceNotFoundException("Radar notification"));
        return new RadarDtos.MarkReadResponse(notificationId, readAt);
    }

    @Transactional(readOnly = true)
    public RadarDtos.PatternPreferencesListResponse getPatternPreferences(long userId) {
        accessPolicy.requireAllowed(userId);
        rls.setUserId(userId);

        Map<Long, String> categoryNames = new HashMap<>();
        for (CategoryLookupService.CategorySnapshot cat : categoryLookupService.findByUser(userId)) {
            categoryNames.put(cat.id(), cat.name());
        }

        List<SpendingRadarRepository.PatternStateRow> states = repository.findAllPatternStates(userId);
        Map<String, String> patternLabels = new HashMap<>();
        List<RadarDtos.PatternPreferenceItemResponse> muted = new ArrayList<>();
        List<RadarDtos.PatternPreferenceItemResponse> necessary = new ArrayList<>();

        for (SpendingRadarRepository.PatternStateRow state : states) {
            String label = resolveSafePatternLabel(state, categoryNames);
            boolean hasLabel = label != null && !label.isBlank();
            patternLabels.put(state.patternId(), hasLabel ? label : "");
            if (state.muted()) {
                muted.add(new RadarDtos.PatternPreferenceItemResponse(
                        state.patternId(),
                        state.evidenceType(),
                        hasLabel ? label : null,
                        hasLabel,
                        state.mutedAt() != null ? state.mutedAt() : state.updatedAt(),
                        state.version()
                ));
            }
            if (state.necessary()) {
                necessary.add(new RadarDtos.PatternPreferenceItemResponse(
                        state.patternId(),
                        state.evidenceType(),
                        hasLabel ? label : null,
                        hasLabel,
                        state.necessaryAt() != null ? state.necessaryAt() : state.updatedAt(),
                        state.version()
                ));
            }
        }

        List<SpendingRadarRepository.ExclusionRow> exclusionRows = repository.findExclusions(userId);
        List<Long> movementIds = exclusionRows.stream()
                .map(SpendingRadarRepository.ExclusionRow::movementId)
                .filter(id -> id != null && id > 0)
                .toList();
        Map<Long, MovementQueryService.RadarExpenseRow> liveMovements =
                movementQueryService.findRadarMovementsByIds(userId, movementIds);

        List<RadarDtos.ExclusionPreferenceItemResponse> exclusions = new ArrayList<>();
        for (SpendingRadarRepository.ExclusionRow ex : exclusionRows) {
            String memberLabel = ex.displayLabel();
            if (ex.scope() == RadarTypes.ExclusionScope.MOVEMENT && ex.movementId() != null) {
                MovementQueryService.RadarExpenseRow live = liveMovements.get(ex.movementId());
                memberLabel = live != null ? live.description() : null;
            }
            boolean hasMemberLabel = memberLabel != null && !memberLabel.isBlank();
            exclusions.add(new RadarDtos.ExclusionPreferenceItemResponse(
                    ex.patternId(),
                    patternLabels.getOrDefault(ex.patternId(), ""),
                    ex.memberId(),
                    ex.scope(),
                    hasMemberLabel ? memberLabel : null,
                    hasMemberLabel,
                    ex.createdAt()
            ));
        }

        return new RadarDtos.PatternPreferencesListResponse(muted, necessary, exclusions);
    }

    @Transactional
    public RadarDtos.PatternActionResponse setPatternMuted(
            long userId,
            String patternId,
            boolean muted,
            Long expectedVersion
    ) {
        accessPolicy.requireAllowed(userId);
        concurrencyGuard.lock(userId);
        rls.setUserId(userId);
        Instant now = clock.instant();

        SpendingRadarRepository.PatternStateRow state = repository.findPatternState(userId, patternId)
                .orElseThrow(() -> new ResourceNotFoundException("Radar pattern"));

        if (state.muted() == muted && (expectedVersion == null || expectedVersion.equals(state.version()))) {
            return new RadarDtos.PatternActionResponse(patternId, muted, state.version());
        }
        boolean updated = repository.updateMuted(userId, patternId, muted, expectedVersion, now);
        if (!updated) {
            throw new BusinessConflictException("RADAR_PATTERN_STALE",
                    "Pattern preference was modified in another session. Refresh and try again.");
        }
        if (muted) {
            repository.withdrawNotificationsByPattern(userId, patternId, now);
        }
        SpendingRadarRepository.PatternStateRow refreshed = repository.findPatternState(userId, patternId).orElseThrow();
        metrics.recordUserAction(muted ? "PATTERN_MUTED" : "PATTERN_UNMUTED");
        return new RadarDtos.PatternActionResponse(patternId, refreshed.muted(), refreshed.version());
    }

    @Transactional
    public RadarDtos.PatternActionResponse setPatternNecessary(
            long userId,
            String patternId,
            boolean necessary,
            Long expectedVersion
    ) {
        accessPolicy.requireAllowed(userId);
        concurrencyGuard.lock(userId);
        rls.setUserId(userId);
        Instant now = clock.instant();

        SpendingRadarRepository.PatternStateRow state = repository.findPatternState(userId, patternId)
                .orElseThrow(() -> new ResourceNotFoundException("Radar pattern"));

        if (state.necessary() == necessary && (expectedVersion == null || expectedVersion.equals(state.version()))) {
            return new RadarDtos.PatternActionResponse(patternId, necessary, state.version());
        }
        boolean updated = repository.updateNecessary(userId, patternId, necessary, expectedVersion, now);
        if (!updated) {
            throw new BusinessConflictException("RADAR_PATTERN_STALE",
                    "Pattern preference was modified in another session. Refresh and try again.");
        }
        SpendingRadarRepository.PatternStateRow refreshed = repository.findPatternState(userId, patternId).orElseThrow();
        metrics.recordUserAction(necessary ? "PATTERN_NECESSARY" : "PATTERN_NOT_NECESSARY");
        return new RadarDtos.PatternActionResponse(patternId, refreshed.necessary(), refreshed.version());
    }

    @Transactional
    public RadarDtos.ExclusionActionResponse addExclusion(long userId, String patternId, String memberId) {
        accessPolicy.requireAllowed(userId);
        concurrencyGuard.lock(userId);
        rls.setUserId(userId);
        Instant now = clock.instant();

        repository.findPatternState(userId, patternId)
                .orElseThrow(() -> new ResourceNotFoundException("Radar pattern"));

        RadarTypes.ExclusionScope scope;
        Long movementId = null;
        String safeLabel = null;
        if (memberId.startsWith("mov_")) {
            scope = RadarTypes.ExclusionScope.MOVEMENT;
            try {
                movementId = Long.parseLong(memberId.substring(4));
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException("Invalid movement member identifier");
            }
            if (!repository.patternHasActiveMember(userId, patternId, memberId, movementId)) {
                throw new ResourceNotFoundException("Radar pattern member");
            }
            MovementQueryService.RadarExpenseRow live =
                    movementQueryService.findRadarMovementsByIds(userId, List.of(movementId)).get(movementId);
            if (live == null) {
                throw new ResourceNotFoundException("Movement");
            }
            safeLabel = live.description();
        } else {
            scope = RadarTypes.ExclusionScope.VARIANT;
            if (!repository.patternHasActiveMember(userId, patternId, memberId, null)) {
                throw new ResourceNotFoundException("Radar pattern member");
            }
            // Derive a representative live description from an authorized notification item carrying this variant
            safeLabel = resolveLiveLabelForVariantMember(userId, patternId, memberId);
        }

        repository.insertExclusionIdempotent(userId, patternId, memberId, scope, movementId, safeLabel, now);
        repository.clearUserSemanticDecisions(userId);

        for (UUID notificationId : repository.findActiveNotificationsByPattern(userId, patternId)) {
            invalidationListener.reconcileNotificationAfterExclusionChange(userId, notificationId, now);
        }
        metrics.recordUserAction("MEMBER_EXCLUDED");
        return new RadarDtos.ExclusionActionResponse(patternId, memberId, scope, true);
    }

    @Transactional
    public RadarDtos.ExclusionActionResponse removeExclusion(long userId, String patternId, String memberId) {
        accessPolicy.requireAllowed(userId);
        concurrencyGuard.lock(userId);
        rls.setUserId(userId);
        Instant now = clock.instant();

        RadarTypes.ExclusionScope scope = memberId.startsWith("mov_")
                ? RadarTypes.ExclusionScope.MOVEMENT
                : RadarTypes.ExclusionScope.VARIANT;
        boolean removed = repository.deleteExclusion(userId, patternId, memberId);
        if (removed) {
            repository.clearUserSemanticDecisions(userId);
            for (UUID notificationId : repository.findActiveNotificationsByPattern(userId, patternId)) {
                invalidationListener.reconcileNotificationAfterExclusionChange(userId, notificationId, now);
            }
            metrics.recordUserAction("MEMBER_RESTORED");
        }
        return new RadarDtos.ExclusionActionResponse(patternId, memberId, scope, false);
    }

    private RadarDtos.RadarPreferencesResponse toPreferencesResponse(
            SpendingRadarRepository.PreferencesRow row,
            String profileCurrency
    ) {
        boolean mismatch = row.maxAmount() != null
                && row.maxAmountCurrency() != null
                && !row.maxAmountCurrency().equals(profileCurrency);
        return new RadarDtos.RadarPreferencesResponse(
                row.frequency(),
                row.timezone(),
                profileCurrency,
                row.maxAmount(),
                row.maxAmountCurrency(),
                mismatch,
                properties.isJevConfigured(),
                row.jevConsentEnabled(),
                row.nextRunAt(),
                row.nextLogicalDate(),
                row.version()
        );
    }

    private Map<UUID, String> resolveNotificationLabels(
            long userId,
            List<SpendingRadarRepository.NotificationRow> notifications
    ) {
        if (notifications.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> categoryNames = new HashMap<>();
        for (CategoryLookupService.CategorySnapshot cat : categoryLookupService.findByUser(userId)) {
            categoryNames.put(cat.id(), cat.name());
        }

        List<UUID> noteNotificationIds = notifications.stream()
                .filter(n -> n.evidenceType() == RadarTypes.EvidenceType.NOTE)
                .map(SpendingRadarRepository.NotificationRow::id)
                .toList();

        List<SpendingRadarRepository.NotificationItemRow> items =
                repository.findNotificationItemsByNotifications(userId, noteNotificationIds);
        List<Long> movementIds = items.stream()
                .map(SpendingRadarRepository.NotificationItemRow::movementId)
                .distinct()
                .toList();
        Map<Long, MovementQueryService.RadarExpenseRow> liveMovements =
                movementQueryService.findRadarMovementsByIds(userId, movementIds);

        Map<UUID, List<String>> descriptionsByNotif = new HashMap<>();
        for (SpendingRadarRepository.NotificationItemRow item : items) {
            MovementQueryService.RadarExpenseRow live = liveMovements.get(item.movementId());
            if (live != null && live.description() != null && !live.description().isBlank()) {
                descriptionsByNotif.computeIfAbsent(item.notificationId(), ignored -> new ArrayList<>())
                        .add(live.description().trim());
            }
        }

        Map<UUID, String> result = new HashMap<>();
        for (SpendingRadarRepository.NotificationRow n : notifications) {
            if (n.evidenceType() == RadarTypes.EvidenceType.CATEGORY) {
                String catName = n.categoryId() != null ? categoryNames.get(n.categoryId()) : null;
                result.put(n.id(), catName != null ? catName : "");
            } else {
                List<String> descs = descriptionsByNotif.getOrDefault(n.id(), List.of());
                result.put(n.id(), mostFrequent(descs));
            }
        }
        return result;
    }

    private String resolveLiveLabelForVariantMember(long userId, String patternId, String memberId) {
        List<UUID> notifIds = repository.findActiveNotificationsByPattern(userId, patternId);
        List<SpendingRadarRepository.NotificationItemRow> items =
                repository.findNotificationItemsByNotifications(userId, notifIds);
        List<Long> matchingMovementIds = items.stream()
                .filter(i -> i.memberId().equals(memberId))
                .map(SpendingRadarRepository.NotificationItemRow::movementId)
                .distinct()
                .toList();
        if (matchingMovementIds.isEmpty()) {
            return null;
        }
        Map<Long, MovementQueryService.RadarExpenseRow> live =
                movementQueryService.findRadarMovementsByIds(userId, matchingMovementIds);
        List<String> descs = matchingMovementIds.stream()
                .map(live::get)
                .filter(m -> m != null && m.description() != null && !m.description().isBlank())
                .map(m -> m.description().trim())
                .toList();
        String label = mostFrequent(descs);
        return label.isBlank() ? null : label;
    }

    private static String resolveSafePatternLabel(
            SpendingRadarRepository.PatternStateRow state,
            Map<Long, String> categoryNames
    ) {
        if (state.evidenceType() == RadarTypes.EvidenceType.CATEGORY && state.categoryId() != null) {
            String liveCategory = categoryNames.get(state.categoryId());
            if (liveCategory != null && !liveCategory.isBlank()) {
                return liveCategory;
            }
        }
        return state.displayLabel();
    }

    private static String mostFrequent(Collection<String> values) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String v : values) {
            counts.merge(v, 1, Integer::sum);
        }
        return counts.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse("");
    }

    private static String encodeCursor(Instant createdAt, UUID id) {
        String raw = createdAt.toEpochMilli() + "|" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private static CursorParts parseCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        if (cursor.length() > 128) {
            throw new IllegalArgumentException("Invalid cursor");
        }
        try {
            String decoded = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            String[] parts = decoded.split("\\|", -1);
            if (parts.length != 2) {
                throw new IllegalArgumentException("Invalid cursor");
            }
            return new CursorParts(Instant.ofEpochMilli(Long.parseLong(parts[0])), UUID.fromString(parts[1]));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid cursor");
        }
    }

    private record CursorParts(Instant createdAt, UUID id) {
    }
}
