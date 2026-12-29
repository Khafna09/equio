package com.equio.backend.insights.services;

import com.equio.backend.insights.domain.RadarTypes;
import com.equio.backend.insights.repositories.SpendingRadarRepository;
import com.equio.backend.shared.events.CategoryChangedEvent;
import com.equio.backend.shared.events.MovementChangedEvent;
import com.equio.backend.transactions.entities.enums.MovementSource;
import com.equio.backend.transactions.entities.enums.MovementType;
import com.equio.backend.transactions.services.MovementQueryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Keeps active Radar notifications and semantic decision caches consistent immediately when a
 * movement is edited/deleted or a category is renamed (runs inside the caller's RLS transaction).
 * Never re-notifies on a correction and never exposes a deleted movement note from a stale snapshot.
 */
@Component
public class RadarInvalidationListener {
    private final SpendingRadarRepository repository;
    private final MovementQueryService movementQueryService;
    private final Clock clock;
    private final boolean schemaAvailable;

    @Autowired
    public RadarInvalidationListener(
            SpendingRadarRepository repository,
            MovementQueryService movementQueryService,
            Clock clock,
            @Value("${spring.flyway.enabled:true}") boolean schemaAvailable
    ) {
        this.repository = repository;
        this.movementQueryService = movementQueryService;
        this.clock = clock;
        this.schemaAvailable = schemaAvailable;
    }

    public RadarInvalidationListener(
            SpendingRadarRepository repository,
            MovementQueryService movementQueryService,
            Clock clock
    ) {
        this(repository, movementQueryService, clock, true);
    }

    @EventListener
    public void onMovementChanged(MovementChangedEvent event) {
        if (!schemaAvailable || event == null || event.userId() == null) {
            return;
        }
        long userId = event.userId();
        Instant now = clock.instant();

        // Invalidate cached semantic decisions when notes may have changed or been deleted.
        if (event.kind() != MovementChangedEvent.ChangeKind.CREATED) {
            repository.clearUserSemanticDecisions(userId);
        }

        if (event.movementId() == null || event.kind() == MovementChangedEvent.ChangeKind.CREATED) {
            return;
        }

        List<UUID> affectedIds = repository.findNotificationsReferencingMovement(userId, event.movementId());
        for (UUID notificationId : affectedIds) {
            reconcileNotification(userId, notificationId, event.movementId(), event.kind(), now);
        }
    }

    @EventListener
    public void onCategoryChanged(CategoryChangedEvent event) {
        if (!schemaAvailable || event == null || event.userId() == null) {
            return;
        }
        repository.clearUserSemanticDecisions(event.userId());
    }

    void reconcileNotificationAfterExclusionChange(long userId, UUID notificationId, Instant now) {
        reconcileNotification(userId, notificationId, null, null, now);
    }

    private void reconcileNotification(
            long userId,
            UUID notificationId,
            Long changedMovementId,
            MovementChangedEvent.ChangeKind kind,
            Instant now
    ) {
        var notificationOpt = repository.findNotificationById(userId, notificationId);
        if (notificationOpt.isEmpty() || notificationOpt.get().status() == RadarTypes.NotificationStatus.WITHDRAWN) {
            return;
        }
        SpendingRadarRepository.NotificationRow notification = notificationOpt.get();

        if (changedMovementId != null && kind == MovementChangedEvent.ChangeKind.DELETED) {
            repository.deleteNotificationItem(userId, notificationId, changedMovementId);
        }

        List<SpendingRadarRepository.NotificationItemRow> items = repository.findAllNotificationItems(userId, notificationId);
        if (items.isEmpty()) {
            repository.updateNotificationAccounting(userId, notificationId, 0, BigDecimal.ZERO, 0, BigDecimal.ZERO,
                    0, 0, RadarTypes.NotificationStatus.WITHDRAWN, now);
            repository.clearPatternDisplayLabel(userId, notification.patternId(), now);
            return;
        }

        List<Long> movementIds = items.stream().map(SpendingRadarRepository.NotificationItemRow::movementId).toList();
        Map<Long, MovementQueryService.RadarExpenseRow> liveMovements =
                movementQueryService.findRadarMovementsByIds(userId, movementIds);

        Set<String> excludedMembers = new HashSet<>();
        for (SpendingRadarRepository.ExclusionRow ex : repository.findExclusions(userId)) {
            if (ex.patternId().equals(notification.patternId())) {
                excludedMembers.add(ex.memberId());
            }
        }

        int includedCount = 0;
        BigDecimal includedSubtotal = BigDecimal.ZERO;
        int totalCount = 0;
        BigDecimal totalAmount = BigDecimal.ZERO;
        Set<LocalDate> distinctDates = new HashSet<>();
        LocalDate minDate = null;
        LocalDate maxDate = null;

        for (SpendingRadarRepository.NotificationItemRow item : items) {
            MovementQueryService.RadarExpenseRow live = liveMovements.get(item.movementId());
            if (live == null
                    || live.type() != MovementType.EXPENSE
                    || live.source() != MovementSource.MANUAL
                    || live.amount() == null
                    || live.amount().signum() <= 0
                    || live.date().toLocalDate().isBefore(notification.windowStart())
                    || live.date().toLocalDate().isAfter(notification.windowEnd())) {
                repository.deleteNotificationItem(userId, notificationId, item.movementId());
                continue;
            }

            boolean userExcluded = excludedMembers.contains("mov_" + item.movementId())
                    || excludedMembers.contains(item.memberId());
            boolean included;
            RadarTypes.ItemInclusionReason reason;
            if (userExcluded) {
                included = false;
                reason = RadarTypes.ItemInclusionReason.USER_EXCLUDED;
            } else if (notification.limitSource() == RadarTypes.LimitSource.PERSONAL
                    && notification.limitAmount() != null) {
                if (live.amount().compareTo(notification.limitAmount()) <= 0) {
                    included = true;
                    reason = RadarTypes.ItemInclusionReason.WITHIN_PERSONAL_LIMIT;
                } else {
                    included = false;
                    reason = RadarTypes.ItemInclusionReason.ABOVE_PERSONAL_LIMIT;
                }
            } else {
                included = true;
                reason = RadarTypes.ItemInclusionReason.FREQUENT_GROUP_REFERENCE;
            }

            repository.updateNotificationItemInclusion(
                    userId, notificationId, item.movementId(), included, reason, live.date(), live.amount());

            totalCount++;
            totalAmount = totalAmount.add(live.amount());
            if (included) {
                includedCount++;
                includedSubtotal = includedSubtotal.add(live.amount());
                LocalDate d = live.date().toLocalDate();
                distinctDates.add(d);
                if (minDate == null || d.isBefore(minDate)) {
                    minDate = d;
                }
                if (maxDate == null || d.isAfter(maxDate)) {
                    maxDate = d;
                }
            }
        }

        int spanDays = (minDate != null && maxDate != null)
                ? (int) ChronoUnit.DAYS.between(minDate, maxDate)
                : 0;
        boolean stillValidHabit = includedCount >= RadarTypes.MIN_HABIT_PURCHASES
                && distinctDates.size() >= RadarTypes.MIN_HABIT_DISTINCT_DATES
                && spanDays >= RadarTypes.MIN_HABIT_SPAN_DAYS;

        RadarTypes.NotificationStatus nextStatus = stillValidHabit
                ? RadarTypes.NotificationStatus.CORRECTED
                : RadarTypes.NotificationStatus.WITHDRAWN;

        repository.updateNotificationAccounting(
                userId,
                notificationId,
                includedCount,
                includedSubtotal,
                totalCount,
                totalAmount,
                distinctDates.size(),
                spanDays,
                nextStatus,
                now
        );
        if (nextStatus == RadarTypes.NotificationStatus.WITHDRAWN && totalCount == 0) {
            repository.clearPatternDisplayLabel(userId, notification.patternId(), now);
        }
    }
}
