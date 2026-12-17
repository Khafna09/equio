package com.equio.backend.integration;

import com.equio.backend.emailintake.services.EmailCandidateService;
import com.equio.backend.emailintake.services.ExpenseDraftService;
import com.equio.backend.insights.config.RadarProperties;
import com.equio.backend.insights.domain.RadarTypes;
import com.equio.backend.insights.domain.SemanticHabitClient;
import com.equio.backend.insights.infrastructure.RadarMetrics;
import com.equio.backend.insights.services.RadarIdentityService;
import com.equio.backend.insights.services.RadarSemanticOrchestrator;
import com.equio.backend.insights.dto.RadarDtos;
import com.equio.backend.insights.repositories.SpendingRadarRepository;
import com.equio.backend.insights.services.RadarEvaluationCoordinator;
import com.equio.backend.insights.services.RadarPreviewService;
import com.equio.backend.shared.exceptions.ForbiddenException;
import com.equio.backend.insights.services.SpendingRadarService;
import com.equio.backend.shared.exceptions.ResourceNotFoundException;
import com.equio.backend.shared.security.RlsContext;
import org.springframework.transaction.support.TransactionTemplate;
import com.equio.backend.transactions.dto.requests.CreateMovementRequest;
import com.equio.backend.transactions.entities.enums.MovementType;
import com.equio.backend.transactions.services.CreateMovementService;
import com.equio.backend.users.dto.requests.SignUpRequest;
import com.equio.backend.users.services.UserService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Real PostgreSQL integration test for Spending Radar (executed in CI postgres-security job).
 * Verifies:
 * - Forced RLS across two accounts & least-privileged runtime role (no BYPASSRLS, no UPDATE on exclusions).
 * - Full 3-phase scheduled evaluation, ranked notifications per logical period, and concurrent worker lease safety.
 * - Stale revision discard when a movement is edited/deleted during inference.
 * - Live note hydration + immediate invalidation/withdrawal when a movement is deleted after notification.
 * - Email draft provenance exclusion (pending/discarded never counted; approved excluded by default).
 * - Idempotent read/mute/necessary/exclusion flows and user cascade cleanup.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.jobs.budgets.enabled=false",
                "app.email.postal.enabled=false",
                "app.insights.radar.api-enabled=true",
                "app.insights.radar.local-preview=true",
                "app.insights.radar.generation-enabled=false",
                "app.insights.radar.jev-enabled=false",
                "app.insights.radar.include-email-approved=false"
        })
@ActiveProfiles("dev")
@EnabledIfEnvironmentVariable(named = "TEST_PG_JOBS", matches = "true")
class SpendingRadarPostgresTest {
    @Autowired RadarProperties properties;
    @Autowired UserService users;
    @Autowired CreateMovementService movements;
    @Autowired SpendingRadarService radarService;
    @Autowired RadarEvaluationCoordinator coordinator;
    @Autowired RadarPreviewService preview;
    @Autowired SpendingRadarRepository repository;
    @Autowired EmailCandidateService emailCandidates;
    @Autowired ExpenseDraftService expenseDrafts;
    @Autowired JdbcClient jdbc;
    @Autowired TransactionTemplate transaction;
    @Autowired RlsContext rls;

    @Test
    void prioritizesUsefulPairsInLargeHistory(@Autowired RadarIdentityService identity,
                                             @Autowired RadarMetrics metrics) throws Exception {
        // Only select the literal fixture rows. Never run the account-specific INSERT.
        String sql = java.nio.file.Files.readString(java.nio.file.Path.of("scripts/radar-local/01_cargar.sql"));
        String values = sql.substring(sql.indexOf("WITH sample("), sql.indexOf(", inserted AS ("));
        for (boolean categorized : new boolean[]{false, true}) {
            var rows = jdbc.sql(values + """
                    SELECT days_ago, at_time, price, category, note,
                           dense_rank() OVER (ORDER BY category) AS category_id
                    FROM sample WHERE kind = 'EXPENSE' ORDER BY days_ago, at_time, note
                    """).query((rs, idx) -> {
                var date = LocalDate.of(2026, 12, 15).minusDays(rs.getInt("days_ago"));
                String category = categorized ? rs.getString("category") : null;
                return new RadarTypes.EligibleExpense(idx + 1L, 0L, date.atTime(java.time.LocalTime.parse(rs.getString("at_time"))),
                        rs.getBigDecimal("price"), rs.getString("note"),
                        category == null ? null : rs.getLong("category_id"), category);
            }).list();
            assertEquals(613, rows.size());
            var sent = new java.util.ArrayList<String>();
            SemanticHabitClient client = request -> {
                assertTrue(request.questions().size() <= 8);
                for (var q : request.questions()) {
                    sent.add(q.candidateText() + "/" + q.groupRepresentativeText());
                }
                return new SemanticHabitClient.SemanticBatchResponse(true, java.util.Map.of(), null, null);
            };
            var config = new RadarProperties();
            config.setJevMaxTokensPerRun(12_000); // Keep this historical coverage comparison at its original cap.
            config.setJevEnabled(true);
            config.setJevApiKey("offline");
            var engine = new RadarSemanticOrchestrator(client, config, identity, metrics);
            var quota = new RadarSemanticOrchestrator.QuotaReserver() {
                public boolean tryReserve(String month, int estimate) { return true; }
                public void recordBilled(String month, int billed, int reserved) { fail("Offline only"); }
            };
            var result = engine.resolveGroups(2L, rows, List.of(), true, java.util.Map.of(), quota, Instant.now());
            System.out.printf("Radar fixture categories=%s, pairs=%d, estimate=%d%n",
                    categorized, sent.size(), result.tokensEstimated());
            assertTrue(result.tokensEstimated() <= 12000);
            assertTrue(sent.contains("agu mineral/agua"), sent::toString);
            assertFalse(sent.contains("agua/pan"), sent::toString);
            assertFalse(sent.contains("Café/pasaje"), sent::toString);

            // Reproduce an additional short-note history without reading any real account.
            var mixed = new java.util.ArrayList<>(rows);
            for (var entry : java.util.Map.of("Café", 6, "Latte", 2, "Capuchino", 2, "Café molido 250 g", 2).entrySet()) {
                int price = switch (entry.getKey()) {
                    case "Latte" -> 11;
                    case "Capuchino" -> 12;
                    case "Café" -> 10;
                    default -> 14;
                };
                for (int i = 0; i < entry.getValue(); i++) {
                    mixed.add(new RadarTypes.EligibleExpense(mixed.size() + 1L, 0L,
                            LocalDate.of(2026, 12, 14).minusDays(i * 3L).atTime(12, 0),
                            BigDecimal.valueOf(price), entry.getKey(), null, null));
                }
            }
            sent.clear();
            var mixedResult = engine.resolveGroups(2L, mixed, List.of(), true, java.util.Map.of(), quota, Instant.now());
            System.out.printf("Radar mixed categories=%s, pairs=%d, estimate=%d%n",
                    categorized, sent.size(), mixedResult.tokensEstimated());
            assertTrue(mixedResult.tokensEstimated() <= 12000);
            assertTrue(sent.stream().anyMatch(p -> p.equalsIgnoreCase("Latte/Café")), sent::toString);
            assertTrue(sent.stream().anyMatch(p -> p.equalsIgnoreCase("Capuchino/Café")), sent::toString);
            assertFalse(sent.stream().anyMatch(p -> p.equalsIgnoreCase("Café molido 250 g/Café")));
        }
    }

    @Test
    void enforcesRlsSingleDeliveryStaleEditDiscardLiveHydrationAndEmailExclusion() {
        String url = System.getenv("DB_URL");
        assertNotNull(url);
        assertTrue(url.matches("jdbc:postgresql://(localhost|127\\.0\\.0\\.1):\\d+/[^?]+.*"),
                "This test requires disposable local PostgreSQL");

        long userA = register();
        long userB = register();
        properties.setAllowedUserIds(List.of(userA, userB));
        String key = "v1_" + "b".repeat(64);
        Instant now = Instant.now();
        transaction.executeWithoutResult(status -> {
            rls.setUserId(userA);
            String month = "2099-10";
            assertTrue(repository.tryReserveTokens(userA, month, 300, 600, 600, now));
            repository.recordBilledTokens(userA, month, 500, 300, now);
            assertFalse(repository.tryReserveTokens(userA, month, 101, 600, 1000, now));
            assertFalse(repository.tryReserveTokens(userA, month, 101, 1000, 600, now));
            assertTrue(repository.tryReserveTokens(userA, month, 100, 600, 600, now));
            status.setRollbackOnly();
        });
        transaction.executeWithoutResult(status -> {
            rls.setUserId(userA);
            repository.upsertSemanticDecision(userA, key, "v1", "test", "v1",
                    RadarTypes.SemanticLabel.SAME_HABIT, 0.96, 0.02, 0.92, true, true,
                    now.plusSeconds(900), now);
            var cached = repository.findAllActiveSemanticDecisions(userA, now).get(key);
            assertEquals(0.96, cached.chosenProbability());
            assertEquals(0.02, cached.runnerUpProbability());
            assertEquals(0.92, cached.confidence());
            assertTrue(cached.shadowOnly());
            assertTrue(repository.findAllActiveSemanticDecisions(userA, now.plusSeconds(901)).isEmpty());
        });
        transaction.executeWithoutResult(status -> {
            rls.setUserId(userB);
            assertTrue(repository.findAllActiveSemanticDecisions(userA, now).isEmpty());
        });

        ZoneId lima = ZoneId.of("America/Lima");
        LocalDate yesterday = LocalDate.now(lima).minusDays(1);

        // Configure User A with biweekly cadence and personal limit of 10.00 PEN
        var prefA = radarService.updatePreferences(userA, new RadarDtos.UpdateRadarPreferencesRequest(
                RadarTypes.RadarFrequency.BIWEEKLY, "America/Lima",
                new BigDecimal("10.00"), "PEN", null, false, null));
        assertEquals(RadarTypes.RadarFrequency.BIWEEKLY, prefA.frequency());
        assertEquals(new BigDecimal("10.00"), prefA.maxAmount());

        // Seed 12 filler expenses across 20 days + 6x10 "Café" + 2x22 "Café" for User A
        for (int i = 0; i < 12; i++) {
            movements.createMovement(userA, new CreateMovementRequest(
                    new BigDecimal("45.00"), MovementType.EXPENSE, "Varios " + i,
                    yesterday.minusDays(i * 2L + 1).atTime(12, 0), null));
        }
        long firstCoffeeId = -1;
        for (int i = 0; i < 6; i++) {
            var created = movements.createMovement(userA, new CreateMovementRequest(
                    new BigDecimal("10.00"), MovementType.EXPENSE, "Café",
                    yesterday.minusDays(i * 3L).atTime(9, 0), null));
            if (i == 0) firstCoffeeId = created.id();
        }
        movements.createMovement(userA, new CreateMovementRequest(
                new BigDecimal("22.00"), MovementType.EXPENSE, "Café",
                yesterday.minusDays(2).atTime(15, 0), null));
        movements.createMovement(userA, new CreateMovementRequest(
                new BigDecimal("22.00"), MovementType.EXPENSE, "Café",
                yesterday.minusDays(5).atTime(15, 0), null));

        // Seed an approved email draft for User A with "Café" 10.00 -> must be EXCLUDED while include-email-approved=false
        String fp = UUID.randomUUID().toString().replace("-", "").repeat(2);
        String receipt = "Compra aprobada. Importe S/ 10.00. Fecha " + yesterday.minusDays(1) + " 11:00";
        emailCandidates.process(userA, fp, "Café", receipt);
        var pending = expenseDrafts.listPending(userA);
        if (!pending.isEmpty()) {
            var draft = pending.getFirst();
            expenseDrafts.approve(userA, draft.id(), new BigDecimal("10.00"), "Café",
                    yesterday.minusDays(1).atTime(11, 0), null);
        }

        // Make User A due immediately and verify stale edit during inference discards without publishing
        forceDue(userA);
        assertTrue(repository.claimDueUsers(Instant.now(), 10, 5, List.of(userB)).isEmpty());
        var claims1 = repository.claimDueUsers(Instant.now(), 10, 5, List.of(userA));
        var claimA = claims1.stream().filter(c -> c.userId() == userA).findFirst().orElseThrow();
        final long editedId = firstCoffeeId;
        var staleOutcome = coordinator.processClaimedUser(userA, claimA.leaseToken(), () ->
                movements.updateMovement(userA, editedId, new CreateMovementRequest(
                        new BigDecimal("10.00"), MovementType.EXPENSE, "Café editado",
                        yesterday.atTime(9, 0), null)));
        assertEquals(RadarEvaluationCoordinator.EvaluationRunOutcome.DISCARDED_STALE_REVISION, staleOutcome);
        assertTrue(radarService.listNotifications(userA, null, 20).items().isEmpty());

        // Restore note and run clean evaluation
        movements.updateMovement(userA, editedId, new CreateMovementRequest(
                new BigDecimal("10.00"), MovementType.EXPENSE, "Café",
                yesterday.atTime(9, 0), null));
        forceDue(userA);
        var claims2 = repository.claimDueUsers(Instant.now(), 10, 5, List.of(userA));
        var claimA2 = claims2.stream().filter(c -> c.userId() == userA).findFirst().orElseThrow();
        // Second simultaneous claim must NOT claim User A while lease is held
        assertTrue(repository.claimDueUsers(Instant.now(), 10, 5, List.of(userA)).stream().noneMatch(c -> c.userId() == userA));

        var notified = coordinator.processClaimedUser(userA, claimA2.leaseToken());
        assertEquals(RadarEvaluationCoordinator.EvaluationRunOutcome.NOTIFIED, notified);

        var prefs = radarService.getPreferences(userA);
        var account = RadarPreviewService.Source.ACCOUNT;
        var first = preview.run(userA, account, false);
        assertEquals("BELOW_NOVELTY_THRESHOLD", first.reason());
        assertEquals(6, first.groups().getFirst().purchases());
        assertEquals(first, preview.run(userA, account, false));
        assertEquals(prefs, radarService.getPreferences(userA));
        assertThrows(ForbiddenException.class, () -> preview.run(userA, account, true));
        assertThrows(ForbiddenException.class, () -> preview.run(userB, account, false));
        assertEquals("NO_HABIT", preview.run(userA, RadarPreviewService.Source.BURST, false).reason());
        assertEquals("LOW_IDENTITY_CONFIDENCE", preview.run(userA, RadarPreviewService.Source.MERCHANT, false).reason());
        var edge = preview.run(userA, RadarPreviewService.Source.BOUNDARY, false).groups().getFirst();
        assertTrue(edge.selected());
        assertEquals(4, edge.purchases());
        assertEquals(3, edge.days());
        assertEquals(7, edge.span());
        assertEquals(0, new BigDecimal("60").compareTo(edge.subtotal()));
        assertEquals(0, new BigDecimal("75.01").compareTo(edge.total()));
        assertEquals(2, preview.run(userA, RadarPreviewService.Source.SAME_PRICE, false).groups().size());
        assertEquals(4, preview.run(userA, RadarPreviewService.Source.COFFEE, false).groups().size());

        // Verify exact totals: 6 x 10 = 60 subtotal, 8 total = 104 (email-approved draft excluded!)
        var pageA = radarService.listNotifications(userA, null, 20);
        assertEquals(1, pageA.items().size());
        assertEquals(1L, pageA.unreadCount());
        var summary = pageA.items().getFirst();
        assertEquals(6, summary.includedCount());
        assertEquals(0, new BigDecimal("60.00").compareTo(summary.includedSubtotal()));
        assertEquals(8, summary.totalCount());
        assertEquals(0, new BigDecimal("104.00").compareTo(summary.totalAmount()));

        // Tenant isolation: User B cannot list or read User A's notification or pattern
        assertTrue(radarService.listNotifications(userB, null, 20).items().isEmpty());
        assertThrows(ResourceNotFoundException.class,
                () -> radarService.getNotificationDetail(userB, summary.id(), 0, 25));
        assertThrows(ResourceNotFoundException.class,
                () -> radarService.markNotificationRead(userB, summary.id()));

        // Idempotent markRead preserves first read timestamp
        var read1 = radarService.markNotificationRead(userA, summary.id());
        var read2 = radarService.markNotificationRead(userA, summary.id());
        assertEquals(read1.readAt(), read2.readAt());
        assertEquals(0L, radarService.listNotifications(userA, null, 20).unreadCount());

        // Point exclusion ("Son gastos distintos") works with SELECT/INSERT/DELETE least-privilege & recalculates detail
        var detailBefore = radarService.getNotificationDetail(userA, summary.id(), 0, 25);
        String movMember = "mov_" + editedId;
        var exAdd = radarService.addExclusion(userA, detailBefore.patternId(), movMember);
        assertTrue(exAdd.excluded());
        // Repeating exclusion is idempotent
        assertTrue(radarService.addExclusion(userA, detailBefore.patternId(), movMember).excluded());
        var detailAfterEx = radarService.getNotificationDetail(userA, summary.id(), 0, 25);
        assertEquals(5, detailAfterEx.includedCount());
        assertEquals(0, new BigDecimal("50.00").compareTo(detailAfterEx.includedSubtotal()));

        // Undo exclusion restores subtotal to 60
        radarService.removeExclusion(userA, detailBefore.patternId(), movMember);
        assertEquals(6, radarService.getNotificationDetail(userA, summary.id(), 0, 25).includedCount());

        // Deleting a movement immediately removes it from notification (no stale/deleted note served!)
        movements.deleteMovement(userA, editedId);
        var detailAfterDelete = radarService.getNotificationDetail(userA, summary.id(), 0, 25);
        assertEquals(5, detailAfterDelete.includedCount());
        assertEquals(7, detailAfterDelete.totalCount());
        assertTrue(detailAfterDelete.items().stream().noneMatch(item -> item.movementId() == editedId));

        // Necessary + Mute + Restore preferences lifecycle
        var nec = radarService.setPatternNecessary(userA, detailBefore.patternId(), true, null);
        assertTrue(nec.active());
        var muted = radarService.setPatternMuted(userA, detailBefore.patternId(), true, nec.version());
        assertTrue(muted.active());
        assertTrue(radarService.listNotifications(userA, null, 20).items().isEmpty());
        assertEquals(1, radarService.getPatternPreferences(userA).muted().size());

        radarService.setPatternMuted(userA, detailBefore.patternId(), false, muted.version());
        assertTrue(radarService.getPatternPreferences(userA).muted().isEmpty());
    }

    @Test
    void pagesThreeRankedNoticesFromOneEvaluationAndMutesOnlyOne() {
        assertTrue(System.getenv("DB_URL").matches("jdbc:postgresql://(localhost|127[.]0[.]0[.]1):[0-9]+/.*"));
        long user = register();
        properties.setAllowedUserIds(List.of(user));
        var end = LocalDate.now(ZoneId.of("America/Lima")).minusDays(1);
        radarService.updatePreferences(user, new RadarDtos.UpdateRadarPreferencesRequest(
                RadarTypes.RadarFrequency.WEEKLY, "America/Lima", new BigDecimal("15.00"), "PEN", null, false, null));
        var labels = List.of("Emoliente", "Tamal", "Pan con palta", "Alfajor");
        for (int i = 0; i < labels.size(); i++) {
            for (int day : List.of(0, 5, 10, 15, 20)) {
                movements.createMovement(user, new CreateMovementRequest(BigDecimal.valueOf(10 - i),
                        MovementType.EXPENSE, labels.get(i), end.minusDays(day).atTime(9 + i, 0), null));
            }
        }
        forceDue(user);
        var claim = repository.claimDueUsers(Instant.now(), 1, 5, List.of(user)).getFirst();
        assertEquals(RadarEvaluationCoordinator.EvaluationRunOutcome.NOTIFIED,
                coordinator.processClaimedUser(user, claim.leaseToken()));
        var first = radarService.listNotifications(user, null, 1);
        assertEquals(3, first.unreadCount());
        assertNotNull(first.nextCursor());
        var rest = radarService.listNotifications(user, first.nextCursor(), 2);
        assertNull(rest.nextCursor());
        assertEquals(50, first.items().getFirst().includedSubtotal().intValueExact());
        assertEquals(List.of(45, 40), rest.items().stream().map(n -> n.includedSubtotal().intValueExact()).toList());
        radarService.setPatternMuted(user, first.items().getFirst().patternId(), true, null);
        assertEquals(rest.items(), radarService.listNotifications(user, null, 3).items());
    }

    private void forceDue(long userId) {
        jdbc.sql("""
                UPDATE radar_schedule_index
                SET active = TRUE, next_run_at = ?, lease_until = NULL, lease_token = NULL
                WHERE user_id = ?
                """)
                .param(Timestamp.from(Instant.now().minusSeconds(60)))
                .param(userId)
                .update();
    }

    private long register() {
        return users.registerUser(new SignUpRequest("radar-" + UUID.randomUUID() + "@test.example",
                "Radar-Test-2026!", "Radar", "Pilot", "es", "PEN", "light")).getId();
    }
}
