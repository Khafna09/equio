package com.equio.backend.insights.services;

import com.equio.backend.emailintake.services.EmailDraftProvenanceService;
import com.equio.backend.insights.config.RadarProperties;
import com.equio.backend.insights.domain.RadarTypes;
import com.equio.backend.transactions.services.MovementQueryService;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Stage 1 eligibility & provenance reader.
 * Reads bounded flat movement projections via MovementQueryService, applies email provenance
 * exclusions before overflow checks (paginating internally via keyset if needed), and builds
 * a deterministic data fingerprint covering inserts, updates, deletes, category changes, and preferences.
 */
@Service
public class RadarEligibilityService {
    private static final int PAGE_CHUNK = 500;
    private static final int MAX_INTERNAL_PAGES = 12;

    private final MovementQueryService movementQueryService;
    private final EmailDraftProvenanceService emailDraftProvenanceService;
    private final RadarProperties properties;

    public RadarEligibilityService(
            MovementQueryService movementQueryService,
            EmailDraftProvenanceService emailDraftProvenanceService,
            RadarProperties properties
    ) {
        this.movementQueryService = movementQueryService;
        this.emailDraftProvenanceService = emailDraftProvenanceService;
        this.properties = properties;
    }

    public EligibleSnapshot loadEligibleExpenses(
            long userId,
            RadarTypes.RadarWindow window,
            long preferencesVersion,
            List<RadarTypes.UserExclusion> exclusions
    ) {
        List<RadarTypes.EligibleExpense> collected = new ArrayList<>();
        LocalDateTime start = window.queryStartInclusive();
        LocalDateTime end = window.queryEndExclusive();
        LocalDateTime cursorDate = null;
        Long cursorId = null;

        int pages = 0;
        while (collected.size() < RadarTypes.FETCH_LIMIT_WITH_OVERFLOW_SENTINEL && pages < MAX_INTERNAL_PAGES) {
            pages++;
            int remaining = RadarTypes.FETCH_LIMIT_WITH_OVERFLOW_SENTINEL - collected.size();
            int batchLimit = properties.isIncludeEmailApproved()
                    ? remaining
                    : Math.min(RadarTypes.FETCH_LIMIT_WITH_OVERFLOW_SENTINEL, Math.max(remaining, PAGE_CHUNK));

            List<MovementQueryService.RadarExpenseRow> rawBatch = movementQueryService.findRadarExpenses(
                    userId, start, end, cursorDate, cursorId, batchLimit);
            if (rawBatch.isEmpty()) {
                break;
            }

            Set<Long> excludedEmailIds = Set.of();
            if (!properties.isIncludeEmailApproved()) {
                List<Long> candidateIds = rawBatch.stream().map(MovementQueryService.RadarExpenseRow::id).toList();
                excludedEmailIds = emailDraftProvenanceService.findApprovedMovementIds(userId, candidateIds);
            }

            for (MovementQueryService.RadarExpenseRow row : rawBatch) {
                if (excludedEmailIds.contains(row.id())) {
                    continue;
                }
                collected.add(new RadarTypes.EligibleExpense(
                        row.id(),
                        row.version(),
                        row.date(),
                        row.amount(),
                        row.description(),
                        row.categoryId(),
                        row.categoryName()
                ));
                if (collected.size() >= RadarTypes.FETCH_LIMIT_WITH_OVERFLOW_SENTINEL) {
                    break;
                }
            }

            if (rawBatch.size() < batchLimit) {
                break;
            }
            MovementQueryService.RadarExpenseRow last = rawBatch.getLast();
            cursorDate = last.date();
            cursorId = last.id();
        }

        String fingerprint = computeDataFingerprint(collected, preferencesVersion, exclusions);
        return new EligibleSnapshot(collected, fingerprint);
    }

    public static String computeDataFingerprint(
            List<RadarTypes.EligibleExpense> expenses,
            long preferencesVersion,
            List<RadarTypes.UserExclusion> exclusions
    ) {
        StringBuilder sb = new StringBuilder(expenses.size() * 48 + 64);
        sb.append("pref=").append(preferencesVersion).append(';');
        if (exclusions != null) {
            exclusions.stream()
                    .map(e -> e.patternId() + ":" + e.memberId())
                    .sorted()
                    .forEach(key -> sb.append("ex=").append(key).append(';'));
        }
        for (RadarTypes.EligibleExpense e : expenses) {
            sb.append(e.id()).append('|')
                    .append(e.version()).append('|')
                    .append(e.date()).append('|')
                    .append(e.amount().stripTrailingZeros().toPlainString()).append('|')
                    .append(e.categoryId() == null ? "-" : e.categoryId()).append('|')
                    .append(e.categoryName() == null ? "-" : RadarIdentityService.sha256Hex(e.categoryName())).append('|')
                    .append(e.description() == null ? "-" : RadarIdentityService.sha256Hex(e.description()))
                    .append('\n');
        }
        return RadarIdentityService.sha256Hex(sb.toString());
    }

    public record EligibleSnapshot(
            List<RadarTypes.EligibleExpense> expenses,
            String dataFingerprint
    ) {
    }
}
