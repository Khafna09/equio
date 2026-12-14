package com.equio.backend.integration;

import com.equio.backend.emailintake.services.EmailCandidateService;
import com.equio.backend.emailintake.services.ExpenseDraftService;
import com.equio.backend.emailintake.services.PostalDeliveryQueue;
import com.equio.backend.shared.exceptions.ResourceNotFoundException;
import com.equio.backend.transactions.services.CreateMovementService;
import com.equio.backend.users.dto.requests.SignUpRequest;
import com.equio.backend.users.services.UserService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"app.jobs.budgets.enabled=false", "app.email.postal.enabled=false"})
@ActiveProfiles("dev")
@EnabledIfEnvironmentVariable(named = "TEST_PG_JOBS", matches = "true")
class EmailIntakePostgresTest {
    @Autowired UserService users;
    @Autowired PostalDeliveryQueue queue;
    @Autowired EmailCandidateService candidates;
    @Autowired ExpenseDraftService drafts;
    @Autowired CreateMovementService movements;

    @Test
    void replayAndRepeatedApprovalProduceOnlyOneMovementForTheOwner() {
        String url = System.getenv("DB_URL");
        assertNotNull(url);
        assertTrue(url.matches("jdbc:postgresql://(localhost|127\\.0\\.0\\.1):\\d+/[^?]+.*"),
                "This test requires disposable local PostgreSQL");
        long owner = register();
        long other = register();
        UUID inbox = UUID.randomUUID();
        UUID delivery = UUID.randomUUID();
        queue.enqueue(owner, inbox, delivery);
        queue.enqueue(owner, inbox, delivery);
        assertTrue(queue.claim(other, inbox).isEmpty());
        var claim = queue.claim(owner, inbox).orElseThrow();
        assertEquals(delivery, claim.emailId());
        assertTrue(queue.claim(owner, inbox).isEmpty());
        String fingerprint = delivery.toString().replace("-", "").repeat(2);
        String receipt = "Compra aprobada. Importe S/ 42.75. Fecha 2025-01-10 10:30";
        assertEquals(EmailCandidateService.Result.DRAFT_CREATED,
                candidates.process(owner, fingerprint, "Compra aprobada", receipt));
        assertEquals(EmailCandidateService.Result.DUPLICATE,
                candidates.process(owner, fingerprint, "Compra aprobada", receipt));
        queue.finish(owner, inbox, claim, EmailCandidateService.Result.DRAFT_CREATED);
        assertTrue(queue.claim(owner, inbox).isEmpty());
        assertTrue(drafts.listPending(other).isEmpty());
        var pending = drafts.listPending(owner);
        assertEquals(1, pending.size());
        var draft = pending.getFirst();
        assertThrows(ResourceNotFoundException.class, () -> drafts.approve(
                other, draft.id(), draft.amount(), null, draft.occurredAt(), null));
        long movement = drafts.approve(owner, draft.id(), draft.amount(), "Fixture", draft.occurredAt(), null);
        assertEquals(movement, drafts.approve(owner, draft.id(), draft.amount(), null, draft.occurredAt(), null));
        assertEquals(new BigDecimal("42.75"), movements.getById(owner, movement).amount());
        assertTrue(drafts.listPending(owner).isEmpty());
    }

    private long register() {
        return users.registerUser(new SignUpRequest("email-" + UUID.randomUUID() + "@test.example",
                "Draft-Test-2026!", "Audit", "Draft", "es", "PEN", "light")).getId();
    }
}
