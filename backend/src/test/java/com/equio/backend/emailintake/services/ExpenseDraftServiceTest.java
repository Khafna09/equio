package com.equio.backend.emailintake.services;

import com.equio.backend.emailintake.domain.ExpenseDraft;
import com.equio.backend.emailintake.domain.EmailDuplicateEvidence;
import com.equio.backend.emailintake.domain.ExpenseDraft.EvidenceKind;
import com.equio.backend.emailintake.domain.ExpenseDraft.Status;
import com.equio.backend.emailintake.repositories.ExpenseDraftRepository;
import com.equio.backend.shared.exceptions.BusinessConflictException;
import com.equio.backend.shared.exceptions.ResourceNotFoundException;
import com.equio.backend.shared.security.FinancialConcurrencyGuard;
import com.equio.backend.shared.security.RlsContext;
import com.equio.backend.transactions.dto.requests.CreateMovementRequest;
import com.equio.backend.transactions.dto.responses.MovementResponse;
import com.equio.backend.transactions.entities.enums.MovementType;
import com.equio.backend.transactions.services.CreateMovementService;
import com.equio.backend.users.services.ProfilePreferencesService;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExpenseDraftServiceTest {
    @Test
    void comparesMerchantAndClockWithoutCombiningSeparatePurchases() {
        var first = evidence(EvidenceKind.BANK, "PEN", "Café Uno", date, date);
        var second = evidence(EvidenceKind.RECEIPT, "PEN", "CAFE*UNO", date.plusMinutes(1), date);
        var later = evidence(EvidenceKind.RECEIPT, "PEN", "Cafe Uno", date.plusMinutes(10), date);
        var different = evidence(EvidenceKind.RECEIPT, "PEN", "Cafe Dos", date, date);
        assertEquals(EmailDuplicateEvidence.Kind.EXACT_FIELDS, EmailDuplicateEvidence.compare(first, second));
        assertEquals(EmailDuplicateEvidence.Kind.NONE, EmailDuplicateEvidence.compare(first, later));
        assertEquals(EmailDuplicateEvidence.Kind.NONE, EmailDuplicateEvidence.compare(first, different));
    }
    private final ExpenseDraftRepository drafts = mock(ExpenseDraftRepository.class);
    private final FinancialConcurrencyGuard guard = mock(FinancialConcurrencyGuard.class);
    private final RlsContext rls = mock(RlsContext.class);
    private final CreateMovementService movements = mock(CreateMovementService.class);
    private final ProfilePreferencesService preferences = mock(ProfilePreferencesService.class);
    private final Validator validator = mock(Validator.class);
    private final ExpenseDraftService service = new ExpenseDraftService(drafts, rls, guard, movements, preferences, validator);
    private final UUID id = UUID.randomUUID();
    private final LocalDateTime date = LocalDateTime.of(2026, 1, 1, 12, 0);
    private final BigDecimal amount = new BigDecimal("42.50");

    @Test
    void repeatedApprovalReturnsOriginalMovementWithoutAnotherWrite() {
        when(drafts.find(1, id)).thenReturn(Optional.of(draft(Status.PENDING, null)), Optional.of(draft(Status.APPROVED, 11L)));
        when(preferences.findPreferences(1L)).thenReturn(new ProfilePreferencesService.Preferences("es", "PEN"));
        var request = new CreateMovementRequest(amount, MovementType.EXPENSE, "Libreria", date, null);
        when(movements.createMovement(1L, request)).thenReturn(
                new MovementResponse(11L, amount, "EXPENSE", "Libreria", date, null, null, null, null, date, "MANUAL"));
        when(drafts.finishPending(1, id, Status.APPROVED, 11L)).thenReturn(true);

        assertEquals(11L, service.approve(1, id, amount, "Libreria", date, null));
        assertEquals(11L, service.approve(1, id, amount, "Libreria", date, null));
        var order = inOrder(guard, rls, drafts, movements);
        order.verify(guard).lock(1L);
        order.verify(rls).setUserId(1L);
        order.verify(drafts).find(1, id);
        order.verify(movements).createMovement(1L, request);
        order.verify(drafts).finishPending(1, id, Status.APPROVED, 11L);
        verifyNoMoreInteractions(movements);
    }

    @Test
    void refundCannotBeApprovedOrLinkedEvenWithConfirmation() {
        var refund = new ExpenseDraft(id, amount, "PEN", "Tienda Uno", date, Status.PENDING, null,
                date.toLocalDate(), ExpenseDraft.ReviewReason.REFUND, null, 0, null, null, null, null, null, null);
        when(drafts.find(1, id)).thenReturn(Optional.of(refund));
        var conflict = assertThrows(BusinessConflictException.class,
                () -> service.approve(1, id, amount, "PEN", refund.description(), date, null,
                        0L, true, java.util.List.of()));
        assertEquals("DRAFT_NOT_EXPENSE", conflict.getCode());
        assertThrows(BusinessConflictException.class, () -> service.link(1, id, 0, 11));
        verify(drafts, times(2)).find(1, id);
        verifyNoMoreInteractions(drafts);
        verifyNoInteractions(movements);
    }

    @Test
    void mismatchedCurrencyForeignDraftAndDiscardNeverCreateMovement() {
        when(drafts.find(1, id)).thenReturn(Optional.of(draft(Status.PENDING, null)));
        when(preferences.findPreferences(1L)).thenReturn(new ProfilePreferencesService.Preferences("es", "USD"));
        when(drafts.finishPending(1, id, Status.DISCARDED, null)).thenReturn(true);

        var conflict = assertThrows(BusinessConflictException.class,
                () -> service.approve(1, id, amount, null, date, null));
        assertEquals("DRAFT_CURRENCY_MISMATCH", conflict.getCode());
        assertThrows(ResourceNotFoundException.class, () -> service.discard(2, id));
        service.discard(1, id);
        verify(drafts).finishPending(1, id, Status.DISCARDED, null);
        verifyNoInteractions(movements);
    }

    @Test
    void suggestsBothWaysButAbstainsWhenEitherSideHasSeveralCandidates() {
        var bank = evidence(EvidenceKind.BANK, null, "ALDERCOURIERMAIL", date, date);
        var receipt = evidence(EvidenceKind.RECEIPT, "USD", "Alder Courier", null, date);
        when(drafts.find(1L, bank.id())).thenReturn(Optional.of(bank));
        when(drafts.find(1L, receipt.id())).thenReturn(Optional.of(receipt));
        when(preferences.findPreferences(1L)).thenReturn(new ProfilePreferencesService.Preferences("es", "PEN"));
        when(drafts.counterparts(1L, bank)).thenReturn(List.of(receipt));
        when(drafts.counterparts(1L, receipt)).thenReturn(List.of(bank));
        var fromBank = service.detail(1L, bank.id(), null, null);
        assertEquals(receipt.id(), fromBank.tentativeRelatedDraft().id());
        assertEquals("USD", fromBank.tentativeRelatedDraft().currency());
        assertNull(fromBank.draft().currency());
        assertNull(fromBank.draft().amount());
        var fromReceipt = service.detail(1L, receipt.id(), null, null);
        assertEquals(bank.id(), fromReceipt.tentativeRelatedDraft().id());
        assertNull(fromReceipt.tentativeRelatedDraft().currency());
        assertEquals(amount, fromReceipt.tentativeRelatedDraft().dollarAmountHint());
        assertTrue(fromReceipt.relatedDrafts().isEmpty());
        verifyNoInteractions(movements);

        var anotherBank = evidence(EvidenceKind.BANK, null, "ALDERCOURIERMAIL", date.plusHours(1), date);
        when(drafts.counterparts(1L, receipt)).thenReturn(List.of(bank, anotherBank));
        assertNull(service.detail(1L, bank.id(), null, null).tentativeRelatedDraft());
        assertNull(service.detail(1L, receipt.id(), null, null).tentativeRelatedDraft());
    }

    @Test
    void twoUnconfirmedDollarValuesNeedUniqueStrongMerchantEvidenceInBothDirections() {
        var bank = evidence(EvidenceKind.BANK, null, "ORCHARD* PREMIUM", date, date);
        var receipt = evidence(EvidenceKind.RECEIPT, null, "Orchard, LLC", null, date);
        when(drafts.find(1L, bank.id())).thenReturn(Optional.of(bank));
        when(drafts.find(1L, receipt.id())).thenReturn(Optional.of(receipt));
        when(preferences.findPreferences(1L)).thenReturn(new ProfilePreferencesService.Preferences("es", "PEN"));
        when(drafts.counterparts(1L, bank)).thenReturn(List.of(receipt));
        when(drafts.counterparts(1L, receipt)).thenReturn(List.of(bank));
        for (var draft : List.of(receipt, bank)) {
            var detail = service.detail(1L, draft.id(), null, null);
            assertTrue(detail.relatedDrafts().isEmpty());
            assertNull(detail.tentativeRelatedDraft().currency());
            assertNull(detail.tentativeRelatedDraft().amount());
            assertEquals(amount, detail.tentativeRelatedDraft().dollarAmountHint());
        }
        for (var other : List.of(
                evidence(EvidenceKind.BANK, null, "ORCHARDS* SERVICE", date, date),
                evidence(EvidenceKind.BANK, null, "ORCHARDMAIL", date, date),
                evidence(EvidenceKind.BANK, null, "ORCHARD", null, date),
                evidence(EvidenceKind.BANK, "PEN", "ORCHARD", date, date),
                evidence(EvidenceKind.BANK, null, "ORCHARD", date.plusDays(1), date.plusDays(1)))) {
            assertEquals(EmailDuplicateEvidence.Kind.NONE, EmailDuplicateEvidence.compare(other, receipt));
        }
        var another = evidence(EvidenceKind.BANK, null, "ORCHARD* BASIC", date, date);
        when(drafts.counterparts(1L, receipt)).thenReturn(List.of(bank, another));
        assertNull(service.detail(1L, bank.id(), null, null).tentativeRelatedDraft());
        assertNull(service.detail(1L, receipt.id(), null, null).tentativeRelatedDraft());
        verifyNoInteractions(movements);
    }

    @Test
    void tentativeMatchesAbstainOnOtherCurrencyNameDayOrHour() {
        var bank = evidence(EvidenceKind.BANK, null, "ALDERCOURIERMAIL", date, date);
        for (var other : List.of(
                evidence(EvidenceKind.RECEIPT, "PEN", "Alder Courier", date, date),
                evidence(EvidenceKind.RECEIPT, "USD", "Alder", date, date),
                evidence(EvidenceKind.RECEIPT, "USD", "Alder Courier", date.plusMinutes(3), date),
                evidence(EvidenceKind.RECEIPT, "USD", "Alder Courier", date.plusDays(1), date.plusDays(1)),
                evidence(EvidenceKind.BANK, "USD", "Alder Courier", date, date))) {
            assertEquals(EmailDuplicateEvidence.Kind.NONE, EmailDuplicateEvidence.compare(bank, other));
        }
    }

    @Test
    void replayKeepsTheExistingDeliveryAndOnlyPassesTheHintForEnrichment() {
        var bank = evidence(EvidenceKind.BANK, null, "ALDERCOURIERMAIL", date, date);
        String fingerprint = "a".repeat(64);
        assertFalse(service.recordReview(1L, fingerprint, bank));
        verify(drafts).storeReplayedHint(1L, fingerprint, bank);
        verifyNoInteractions(movements);
    }

    private ExpenseDraft evidence(EvidenceKind kind, String currency, String name, LocalDateTime time, LocalDateTime day) {
        return new ExpenseDraft(UUID.randomUUID(), currency == null ? null : amount, currency, name, time,
                Status.PENDING, null, day.toLocalDate(), ExpenseDraft.ReviewReason.INCOMPLETE, null, 0,
                null, null, null, null, kind, currency == null ? amount : null);
    }

    private ExpenseDraft draft(Status status, Long movementId) {
        return new ExpenseDraft(id, amount, "PEN", "Libreria", date, status, movementId);
    }
}
