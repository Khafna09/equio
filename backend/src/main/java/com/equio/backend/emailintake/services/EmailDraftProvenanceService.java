package com.equio.backend.emailintake.services;

import com.equio.backend.emailintake.repositories.ExpenseDraftRepository;
import com.equio.backend.shared.security.RlsContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Set;

/**
 * Read-only provenance facade exposing only authorized movement IDs linked to approved
 * email expense drafts, without exposing draft payloads, pending drafts, or email content.
 */
@Service
public class EmailDraftProvenanceService {
    private final ExpenseDraftRepository drafts;
    private final RlsContext rls;

    public EmailDraftProvenanceService(ExpenseDraftRepository drafts, RlsContext rls) {
        this.drafts = drafts;
        this.rls = rls;
    }

    @Transactional(readOnly = true)
    public Set<Long> findApprovedMovementIds(long userId, Collection<Long> candidateMovementIds) {
        if (candidateMovementIds == null || candidateMovementIds.isEmpty()) {
            return Set.of();
        }
        rls.setUserId(userId);
        return drafts.findApprovedMovementIds(userId, candidateMovementIds);
    }
}
