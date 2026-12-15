package com.equio.backend.insights.services;

import com.equio.backend.insights.domain.RadarTypes;
import com.equio.backend.insights.repositories.SpendingRadarRepository;
import com.equio.backend.shared.events.CategoryChangedEvent;
import com.equio.backend.shared.events.MovementChangedEvent;
import com.equio.backend.transactions.entities.enums.MovementSource;
import com.equio.backend.transactions.entities.enums.MovementType;
import com.equio.backend.transactions.services.MovementQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RadarInvalidationListenerTest {
    private static final Instant NOW = Instant.parse("2026-12-14T15:00:00Z");
    private static final String PATTERN_ID = "v1_" + "a".repeat(64);

    private SpendingRadarRepository repository;
    private MovementQueryService movementQueryService;
    private RadarInvalidationListener listener;

    @BeforeEach
    void setUp() {
        repository = mock(SpendingRadarRepository.class);
        movementQueryService = mock(MovementQueryService.class);
        listener = new RadarInvalidationListener(repository, movementQueryService, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void withdrawsNotificationWhenEditedMovementBecomesIncomeAndDropsBelowHabitThreshold() {
        UUID notifId = UUID.randomUUID();
        when(repository.findNotificationsReferencingMovement(7L, 101L)).thenReturn(List.of(notifId));
        when(repository.findNotificationById(7L, notifId)).thenReturn(Optional.of(activeNotification(notifId, new BigDecimal("15.00"))));
        when(repository.findExclusions(7L)).thenReturn(List.of());
        when(repository.findAllNotificationItems(7L, notifId)).thenReturn(List.of(
                item(notifId, 101L, LocalDate.of(2026, 11, 20), "10.00"),
                item(notifId, 102L, LocalDate.of(2026, 11, 15), "10.00"),
                item(notifId, 103L, LocalDate.of(2026, 11, 10), "10.00"),
                item(notifId, 104L, LocalDate.of(2026, 11, 5), "10.00")
        ));

        // Movement 101 was changed to INCOME -> must be removed, leaving only 3 expenses -> WITHDRAWN
        when(movementQueryService.findRadarMovementsByIds(eq(7L), anyCollection())).thenReturn(Map.of(
                101L, new MovementQueryService.RadarExpenseRow(101L, 1L, LocalDate.of(2026, 11, 20).atTime(9, 0),
                        new BigDecimal("10.00"), MovementType.INCOME, MovementSource.MANUAL, "Ingreso", null, null),
                102L, expenseRow(102L, LocalDate.of(2026, 11, 15), "10.00"),
                103L, expenseRow(103L, LocalDate.of(2026, 11, 10), "10.00"),
                104L, expenseRow(104L, LocalDate.of(2026, 11, 5), "10.00")
        ));

        listener.onMovementChanged(new MovementChangedEvent(7L, 101L, MovementChangedEvent.ChangeKind.UPDATED));

        verify(repository).clearUserSemanticDecisions(7L);
        verify(repository).deleteNotificationItem(7L, notifId, 101L);
        verify(repository).updateNotificationAccounting(
                eq(7L), eq(notifId), eq(3), eq(new BigDecimal("30.00")),
                eq(3), eq(new BigDecimal("30.00")), eq(3), eq(10),
                eq(RadarTypes.NotificationStatus.WITHDRAWN), eq(NOW));
    }

    @Test
    void marksNotificationCorrectedWhenEditedAmountExceedsPersonalLimitButHabitStillHolds() {
        UUID notifId = UUID.randomUUID();
        when(repository.findNotificationsReferencingMovement(7L, 105L)).thenReturn(List.of(notifId));
        when(repository.findNotificationById(7L, notifId)).thenReturn(Optional.of(activeNotification(notifId, new BigDecimal("10.00"))));
        when(repository.findExclusions(7L)).thenReturn(List.of());
        when(repository.findAllNotificationItems(7L, notifId)).thenReturn(List.of(
                item(notifId, 101L, LocalDate.of(2026, 11, 20), "10.00"),
                item(notifId, 102L, LocalDate.of(2026, 11, 15), "10.00"),
                item(notifId, 103L, LocalDate.of(2026, 11, 10), "10.00"),
                item(notifId, 104L, LocalDate.of(2026, 11, 5), "10.00"),
                item(notifId, 105L, LocalDate.of(2026, 11, 12), "10.00")
        ));
        when(movementQueryService.findRadarMovementsByIds(eq(7L), anyCollection())).thenReturn(Map.of(
                101L, expenseRow(101L, LocalDate.of(2026, 11, 20), "10.00"),
                102L, expenseRow(102L, LocalDate.of(2026, 11, 15), "10.00"),
                103L, expenseRow(103L, LocalDate.of(2026, 11, 10), "10.00"),
                104L, expenseRow(104L, LocalDate.of(2026, 11, 5), "10.00"),
                105L, expenseRow(105L, LocalDate.of(2026, 11, 12), "25.00")
        ));

        listener.onMovementChanged(new MovementChangedEvent(7L, 105L, MovementChangedEvent.ChangeKind.UPDATED));

        verify(repository).updateNotificationItemInclusion(
                eq(7L), eq(notifId), eq(105L), eq(false),
                eq(RadarTypes.ItemInclusionReason.ABOVE_PERSONAL_LIMIT), any(), eq(new BigDecimal("25.00")));
        verify(repository).updateNotificationAccounting(
                eq(7L), eq(notifId), eq(4), eq(new BigDecimal("40.00")),
                eq(5), eq(new BigDecimal("65.00")), eq(4), eq(15),
                eq(RadarTypes.NotificationStatus.CORRECTED), eq(NOW));
    }

    @Test
    void clearsSemanticDecisionsWhenCategoryChanges() {
        listener.onCategoryChanged(new CategoryChangedEvent(7L, 12L));
        verify(repository).clearUserSemanticDecisions(7L);
    }

    private SpendingRadarRepository.NotificationRow activeNotification(UUID id, BigDecimal limit) {
        return new SpendingRadarRepository.NotificationRow(
                id, 7L, LocalDate.of(2026, 11, 30), PATTERN_ID, RadarTypes.EvidenceType.NOTE, null,
                LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), "PEN",
                limit, RadarTypes.LimitSource.PERSONAL,
                5, new BigDecimal("50.00"), 5, new BigDecimal("50.00"), 5, 15,
                null, null, null, null, null,
                RadarTypes.NotificationStatus.ACTIVE, null, 0L, NOW
        );
    }

    private SpendingRadarRepository.NotificationItemRow item(UUID notifId, long movId, LocalDate date, String amount) {
        return new SpendingRadarRepository.NotificationItemRow(
                notifId, movId, PATTERN_ID, true, RadarTypes.ItemInclusionReason.WITHIN_PERSONAL_LIMIT,
                date.atTime(9, 0), new BigDecimal(amount));
    }

    private MovementQueryService.RadarExpenseRow expenseRow(long id, LocalDate date, String amount) {
        return new MovementQueryService.RadarExpenseRow(
                id, 1L, date.atTime(9, 0), new BigDecimal(amount),
                MovementType.EXPENSE, MovementSource.MANUAL, "Café", 1L, "Alimentación");
    }
}
