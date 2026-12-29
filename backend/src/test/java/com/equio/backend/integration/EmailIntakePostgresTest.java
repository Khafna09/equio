package com.equio.backend.integration;

import com.equio.backend.emailintake.services.EmailCandidateService;
import com.equio.backend.emailintake.services.ExpenseDraftService;
import com.equio.backend.emailintake.services.PostalDeliveryQueue;
import com.equio.backend.shared.exceptions.ResourceNotFoundException;
import com.equio.backend.shared.exceptions.BusinessConflictException;
import com.equio.backend.emailintake.domain.ExpenseDraft;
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
import java.util.List;
import java.time.LocalDateTime;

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
                candidates.processIncoming(owner, fingerprint, "Compra aprobada", receipt, null));
        assertEquals(EmailCandidateService.Result.DUPLICATE,
                candidates.processIncoming(owner, fingerprint, "Compra aprobada", receipt, null));
        queue.finish(owner, inbox, claim, EmailCandidateService.Result.DRAFT_CREATED);
        assertTrue(queue.claim(owner, inbox).isEmpty());
        assertTrue(drafts.listPending(other).isEmpty());
        var pending = drafts.listPending(owner);
        assertEquals(1, pending.size());
        var draft = pending.getFirst();
        assertThrows(ResourceNotFoundException.class, () -> drafts.approve(
                other, draft.id(), draft.amount(), null, draft.occurredAt(), null));
        assertEquals(ExpenseDraft.ReviewReason.UNVERIFIED_SOURCE, draft.reviewReason());
        assertThrows(BusinessConflictException.class, () -> drafts.approve(owner, draft.id(), draft.amount(),
                "PEN", "Fixture", draft.occurredAt(), null, draft.version(), false, List.of()));
        var saved = drafts.edit(owner, draft.id(), 0, draft.amount(), "PEN", "Nombre corregido",
                draft.occurredAt(), draft.operationDate(), null);
        assertEquals("Nombre corregido", saved.description());
        assertThrows(BusinessConflictException.class, () -> drafts.discard(owner, draft.id(), 0L));
        long movement = drafts.approve(owner, draft.id(), draft.amount(), "PEN", saved.description(),
                draft.occurredAt(), null, saved.version(), true, List.of());
        assertEquals(movement, drafts.approve(owner, draft.id(), draft.amount(), "PEN", saved.description(),
                draft.occurredAt(), null, saved.version(), true, List.of()));
        assertEquals(new BigDecimal("42.75"), movements.getById(owner, movement).amount());
        assertTrue(drafts.listPending(owner).isEmpty());
    }

    @Test
    void completesDateOnlyAndLinksRepeatedDeliveryWithoutCreatingAnotherCharge() {
        long owner = register();
        String receipt = "Total pagado: S/ 19.60\nFecha: 20 de noviembre de 2025";
        assertEquals(EmailCandidateService.Result.DRAFT_CREATED,
                candidates.processIncoming(owner, "b".repeat(64), "Recibo", receipt, null));
        var record = drafts.listPending(owner).getFirst();
        assertNull(record.occurredAt());
        assertNotNull(record.operationDate());
        var time = LocalDateTime.of(2025, 11, 20, 10, 0);
        long first = drafts.approve(owner, record.id(), record.amount(), "PEN", "Compra",
                time, null, record.version(), true, List.of());
        assertEquals(EmailCandidateService.Result.DRAFT_CREATED,
                candidates.processIncoming(owner, "c".repeat(64), "Recibo reenviado", receipt, null));
        var repeated = drafts.listPending(owner).getFirst();
        assertEquals(first, drafts.detail(owner, repeated.id(), null, null).matches().getFirst().id());
        assertEquals("DRAFT_POSSIBLE_DUPLICATE", assertThrows(BusinessConflictException.class,
                () -> drafts.approve(owner, repeated.id(), repeated.amount(), "PEN", "Copia",
                        time, null, repeated.version(), true, List.of())).getCode());
        drafts.link(owner, repeated.id(), repeated.version(), first);
        assertTrue(drafts.listPending(owner).isEmpty());
    }

    private long register() {
        return users.registerUser(new SignUpRequest("email-" + UUID.randomUUID() + "@test.example",
                "Draft-Test-2026!", "Audit", "Draft", "es", "PEN", "light")).getId();
    }
}
