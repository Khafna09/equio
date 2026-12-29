package com.equio.backend.emailintake.services;

import com.equio.backend.emailintake.domain.ExpenseDraft;
import com.equio.backend.emailintake.domain.EmailDuplicateEvidence;
import com.equio.backend.emailintake.domain.EmailDuplicateEvidence.Kind;
import com.equio.backend.emailintake.domain.ExpenseDraft.Status;
import com.equio.backend.emailintake.domain.ExpenseDraft.ReviewReason;
import com.equio.backend.emailintake.repositories.ExpenseDraftRepository;
import com.equio.backend.shared.exceptions.BusinessConflictException;
import com.equio.backend.shared.exceptions.ResourceNotFoundException;
import com.equio.backend.shared.security.FinancialConcurrencyGuard;
import com.equio.backend.shared.security.RlsContext;
import com.equio.backend.transactions.dto.requests.CreateMovementRequest;
import com.equio.backend.transactions.entities.enums.MovementType;
import com.equio.backend.transactions.services.CreateMovementService;
import com.equio.backend.users.services.ProfilePreferencesService;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Service
public class ExpenseDraftService {
    private final ExpenseDraftRepository drafts;
    private final RlsContext rls;
    private final FinancialConcurrencyGuard guard;
    private final CreateMovementService movements;
    private final ProfilePreferencesService preferences;
    private final Validator validator;

    public ExpenseDraftService(ExpenseDraftRepository drafts, RlsContext rls, FinancialConcurrencyGuard guard,
                               CreateMovementService movements, ProfilePreferencesService preferences, Validator validator) {
        this.drafts = drafts;
        this.rls = rls;
        this.guard = guard;
        this.movements = movements;
        this.preferences = preferences;
        this.validator = validator;
    }

    @Transactional
    public boolean recordCandidate(long userId, String deliveryFingerprint, BigDecimal amount, String currency,
                                   String description, LocalDateTime occurredAt) {
        if (deliveryFingerprint == null || !deliveryFingerprint.matches("[0-9a-f]{64}")
                || currency == null || !currency.matches("[A-Z]{3}")) {
            throw new IllegalArgumentException("Invalid draft metadata");
        }
        toValidatedMovement(amount, description, occurredAt, null);
        rls.setUserId(userId);
        return drafts.insertIfNew(userId, deliveryFingerprint,
                new ExpenseDraft(UUID.randomUUID(), amount, currency, description, occurredAt, Status.PENDING, null));
    }

    @Transactional(readOnly = true)
    public List<ExpenseDraft> listPending(long userId) {
        rls.setUserId(userId);
        return drafts.findPending(userId, 100);
    }

    @Transactional
    public boolean recordReview(long userId, String fingerprint, ExpenseDraft draft) {
        guard.lock(userId);
        rls.setUserId(userId);
        boolean created = drafts.insertIfNew(userId, fingerprint, draft);
        if (!created && draft.evidenceKind() == ExpenseDraft.EvidenceKind.BANK
                && draft.amount() != null && draft.currency() != null && draft.occurredAt() != null
                && draft.originalAmount() == null && draft.description() != null
                && (draft.reviewReason() == ExpenseDraft.ReviewReason.AMBIGUOUS
                    || draft.reviewReason() == ExpenseDraft.ReviewReason.UNVERIFIED_SOURCE)) {
            drafts.completeUntouchedBankDraft(userId, fingerprint, draft);
        }
        if (!created && draft.dollarAmountHint() != null && draft.description() != null && draft.operationDate() != null) {
            drafts.storeReplayedHint(userId, fingerprint, draft);
        }
        return created;
    }

    @Transactional(readOnly = true)
    public List<ExpenseDraft> page(long userId, int size, long offset) {
        rls.setUserId(userId);
        return drafts.findPending(userId, size, offset);
    }

    public record RelatedDraft(UUID id, String description, LocalDateTime occurredAt) {}
    public record TentativeDraft(UUID id, String description, LocalDateTime occurredAt,
                                 BigDecimal amount, String currency, BigDecimal dollarAmountHint) {}
    public record ReviewDetail(ExpenseDraft draft, String profileCurrency,
                               List<ExpenseDraftRepository.PossibleMatch> matches, List<RelatedDraft> relatedDrafts,
                               TentativeDraft tentativeRelatedDraft) {}

    private TentativeDraft tentative(long userId, ExpenseDraft draft, List<ExpenseDraft> candidates) {
        if (candidates.size() > ExpenseDraftRepository.COMPARISON_LIMIT) return null;
        var plausible = candidates.stream().filter(other -> EmailDuplicateEvidence.compare(draft, other) != Kind.NONE)
                .limit(2).toList();
        if (plausible.size() != 1) return null;
        var other = plausible.getFirst();
        if (EmailDuplicateEvidence.compare(draft, other) != Kind.TENTATIVE) return null;

        // The same receipt must not also be a plausible match for a second bank notification (or vice versa).
        var reverse = drafts.counterparts(userId, other);
        if (reverse.size() > ExpenseDraftRepository.COMPARISON_LIMIT) return null;
        var choices = reverse.stream().filter(row -> EmailDuplicateEvidence.compare(other, row) != Kind.NONE)
                .limit(2).toList();
        return choices.size() == 1 && choices.getFirst().id().equals(draft.id())
                ? new TentativeDraft(other.id(), other.description(), other.occurredAt(),
                        other.amount(), other.currency(), other.dollarAmountHint()) : null;
    }

    @Transactional(readOnly = true)
    public ReviewDetail detail(long userId, UUID id, BigDecimal amount, LocalDate day) {
        rls.setUserId(userId);
        var draft = requireDraft(userId, id);
        var currency = preferences.findPreferences(userId).currency();
        var candidates = EmailDuplicateEvidence.eligible(draft) ? drafts.counterparts(userId, draft) : List.<ExpenseDraft>of();
        var related = candidates.stream().filter(other -> EmailDuplicateEvidence.compare(draft, other) == Kind.EXACT_FIELDS)
                .limit(5).map(other -> new RelatedDraft(other.id(), other.description(), other.occurredAt())).toList();
        return new ReviewDetail(draft, currency, amount != null && day != null
                ? matches(userId, amount, day)
                : currency.equals(draft.currency()) ? matches(userId, draft.amount(), draft.operationDate()) : List.of(),
                related, tentative(userId, draft, candidates));
    }

    @Transactional
    public ExpenseDraft edit(long userId, UUID id, long version, BigDecimal amount, String currency,
                             String description, LocalDateTime time, LocalDate day, Long categoryId) {
        guard.lock(userId);
        rls.setUserId(userId);
        requirePending(requireDraft(userId, id));
        requireCategory(userId, categoryId);
        if (!drafts.savePending(userId, id, version, amount, currency, description, time,
                time == null ? day : time.toLocalDate(), categoryId)) {
            throw conflict("DRAFT_VERSION_CONFLICT");
        }
        return requireDraft(userId, id);
    }

    @Transactional
    public long approve(long userId, UUID id, BigDecimal amount, String description, LocalDateTime occurredAt, Long categoryId) {
        return approve(userId, id, amount, null, description, occurredAt, categoryId, null, false, List.of());
    }

    @Transactional
    public long approve(long userId, UUID id, BigDecimal amount, String currency, String description,
                        LocalDateTime occurredAt, Long categoryId, Long version, boolean confirmedExpense,
                        List<Long> reviewedMatchIds) {
        guard.lock(userId);
        rls.setUserId(userId);
        var draft = requireDraft(userId, id);
        if (draft.status() == Status.APPROVED) {
            return draft.movementId();
        }
        requirePending(draft);
        if (version != null && draft.version() != version) throw conflict("DRAFT_VERSION_CONFLICT");
        if (draft.reviewReason() == ReviewReason.REFUND || draft.reviewReason() == ReviewReason.CARD_PAYMENT) {
            throw conflict("DRAFT_NOT_EXPENSE");
        }
        if (draft.reviewReason() != null && !confirmedExpense) throw conflict("DRAFT_EXPENSE_CONFIRMATION_REQUIRED");
        if (!preferences.findPreferences(userId).currency().equals(currency == null ? draft.currency() : currency)) {
            throw new BusinessConflictException("DRAFT_CURRENCY_MISMATCH", "Draft currency must match the profile currency.");
        }
        var request = toValidatedMovement(amount, description, occurredAt, categoryId);
        if (version != null) {
            requireCategory(userId, categoryId);
            if (!reviewedMatchIds.containsAll(matches(userId, amount, occurredAt.toLocalDate())
                    .stream().map(ExpenseDraftRepository.PossibleMatch::id).toList())) {
                throw conflict("DRAFT_POSSIBLE_DUPLICATE");
            }
            if (!drafts.savePending(userId, id, version, amount, currency, description,
                    occurredAt, occurredAt.toLocalDate(), categoryId)) throw conflict("DRAFT_VERSION_CONFLICT");
        }
        long movementId = movements.createMovement(userId, request).id();
        finish(userId, id, Status.APPROVED, movementId);
        return movementId;
    }

    @Transactional
    public void discard(long userId, UUID id) {
        discard(userId, id, null);
    }

    @Transactional
    public void discard(long userId, UUID id, Long version) {
        guard.lock(userId);
        rls.setUserId(userId);
        var draft = requireDraft(userId, id);
        if (draft.status() == Status.DISCARDED) {
            return;
        }
        requirePending(draft);
        if (version != null && draft.version() != version) throw conflict("DRAFT_VERSION_CONFLICT");
        finish(userId, id, Status.DISCARDED, null);
    }

    private List<ExpenseDraftRepository.PossibleMatch> matches(long userId, BigDecimal amount, LocalDate day) {
        return amount == null || day == null ? List.of() : drafts.findPossibleMatches(userId, amount, day);
    }

    @Transactional
    public void link(long userId, UUID id, long version, long movementId) {
        guard.lock(userId);
        rls.setUserId(userId);
        var draft = requireDraft(userId, id);
        requirePending(draft);
        if (draft.reviewReason() == ReviewReason.REFUND || draft.reviewReason() == ReviewReason.CARD_PAYMENT
                || !preferences.findPreferences(userId).currency().equals(draft.currency())
                || matches(userId, draft.amount(), draft.operationDate()).stream().noneMatch(m -> m.id() == movementId)) {
            throw conflict("DRAFT_MATCH_CHANGED");
        }
        if (!drafts.linkPending(userId, id, version, movementId)) throw conflict("DRAFT_VERSION_CONFLICT");
    }

    private void requireCategory(long userId, Long categoryId) {
        if (categoryId != null && !drafts.ownsCategory(userId, categoryId)) throw new ResourceNotFoundException("Category");
    }

    private static BusinessConflictException conflict(String code) {
        return new BusinessConflictException(code, "The email draft requires review.");
    }

    private ExpenseDraft requireDraft(long userId, UUID id) {
        return drafts.find(userId, id).orElseThrow(() -> new ResourceNotFoundException("Expense draft"));
    }

    private static void requirePending(ExpenseDraft draft) {
        if (draft.status() != Status.PENDING) {
            throw new BusinessConflictException("DRAFT_ALREADY_RESOLVED", "Expense draft has already been resolved.");
        }
    }

    private void finish(long userId, UUID id, Status status, Long movementId) {
        if (!drafts.finishPending(userId, id, status, movementId)) {
            throw new BusinessConflictException("DRAFT_ALREADY_RESOLVED", "Expense draft has already been resolved.");
        }
    }

    private CreateMovementRequest toValidatedMovement(BigDecimal amount, String description, LocalDateTime date, Long categoryId) {
        var request = new CreateMovementRequest(amount, MovementType.EXPENSE, description, date, categoryId);
        var violations = validator.validate(request);
        if (!violations.isEmpty()) {
            throw new ConstraintViolationException(violations);
        }
        return request;
    }
}
