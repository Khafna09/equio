package com.equio.backend.insights.domain;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Objects;

/**
 * Pure Stage 7 cadence & local-midnight scheduler calculator.
 * - Weekly = +7 local days; Biweekly = +14 local days; Monthly = anchored day-of-month clamped
 *   to month length without losing the original anchor (Jan 31 -> Feb 28/29 -> Mar 31).
 * - Execution timestamp is scheduled shortly after local midnight (00:05) following logical closing day D,
 *   handling DST transitions safely without fixed-second arithmetic.
 */
public final class RadarCadenceCalculator {
    private static final LocalTime RUN_OFFSET_AFTER_CLOSE = LocalTime.of(0, 5);

    public ZoneId requireValidIanaZone(String timezone) {
        if (timezone == null || timezone.isBlank() || timezone.length() > 64) {
            throw new IllegalArgumentException("A valid IANA timezone is required");
        }
        String trimmed = timezone.trim();
        // Reject ambiguous short legacy IDs (e.g. EST, PST); require canonical Region/City or UTC.
        if (!trimmed.equals("UTC") && !trimmed.equals("Etc/UTC") && !trimmed.contains("/")) {
            throw new IllegalArgumentException("Timezone must be a canonical IANA identifier");
        }
        try {
            ZoneId zone = ZoneId.of(trimmed);
            if (!ZoneId.getAvailableZoneIds().contains(zone.getId())) {
                throw new IllegalArgumentException("Unknown IANA timezone");
            }
            return zone;
        } catch (DateTimeException ex) {
            throw new IllegalArgumentException("Invalid IANA timezone", ex);
        }
    }

    /**
     * Computes the initial next schedule when enabling Radar or switching frequency,
     * never replaying historical backlogs.
     */
    public ScheduleSlot scheduleNextFromNow(
            RadarTypes.RadarFrequency frequency,
            ZoneId zone,
            LocalDate existingAnchor,
            Instant now
    ) {
        Objects.requireNonNull(frequency, "frequency");
        Objects.requireNonNull(zone, "zone");
        Objects.requireNonNull(now, "now");
        if (frequency == RadarTypes.RadarFrequency.DISABLED) {
            return ScheduleSlot.disabled();
        }
        LocalDate todayLocal = ZonedDateTime.ofInstant(now, zone).toLocalDate();
        LocalDate anchor = existingAnchor != null ? existingAnchor : todayLocal;
        LocalDate nextClosingDate = switch (frequency) {
            case WEEKLY -> todayLocal.plusDays(6); // closes 7 days from start (today..today+6), runs morning of today+7
            case BIWEEKLY -> todayLocal.plusDays(13); // 14-day cadence
            case MONTHLY -> nextMonthlyClosingAfter(anchor, todayLocal);
            case DISABLED -> throw new IllegalStateException("Unreachable");
        };
        Instant runAt = executionInstantAfterClose(nextClosingDate, zone);
        return new ScheduleSlot(anchor, nextClosingDate, runAt);
    }

    /**
     * Advances from a completed or skipped logical closing date to the single next upcoming closing date.
     * If downtime caused multiple missed periods, advances strictly to the most recent overdue period
     * (never emitting a burst of backlogged runs) or the next future period if already caught up.
     */
    public ScheduleSlot advanceAfterEvaluation(
            RadarTypes.RadarFrequency frequency,
            ZoneId zone,
            LocalDate anchor,
            LocalDate completedLogicalDate,
            Instant now
    ) {
        Objects.requireNonNull(frequency, "frequency");
        Objects.requireNonNull(zone, "zone");
        Objects.requireNonNull(now, "now");
        if (frequency == RadarTypes.RadarFrequency.DISABLED) {
            return ScheduleSlot.disabled();
        }
        LocalDate effectiveAnchor = anchor != null ? anchor : completedLogicalDate;
        LocalDate next = stepOnce(frequency, effectiveAnchor, completedLogicalDate);
        LocalDate lastCompletedLocalDay = ZonedDateTime.ofInstant(now, zone).toLocalDate().minusDays(1);

        // If we are far behind due to downtime, jump so at most the single most recent overdue period runs.
        while (true) {
            LocalDate following = stepOnce(frequency, effectiveAnchor, next);
            if (!following.isAfter(lastCompletedLocalDay)) {
                next = following;
            } else {
                break;
            }
        }
        return new ScheduleSlot(effectiveAnchor, next, executionInstantAfterClose(next, zone));
    }

    public LocalDate stepOnce(RadarTypes.RadarFrequency frequency, LocalDate anchor, LocalDate currentClosingDate) {
        return switch (frequency) {
            case WEEKLY -> currentClosingDate.plusDays(7);
            case BIWEEKLY -> currentClosingDate.plusDays(14);
            case MONTHLY -> {
                int anchorDay = anchor.getDayOfMonth();
                YearMonth nextMonth = YearMonth.from(currentClosingDate).plusMonths(1);
                int day = Math.min(anchorDay, nextMonth.lengthOfMonth());
                yield nextMonth.atDay(day);
            }
            case DISABLED -> throw new IllegalArgumentException("Cannot advance DISABLED cadence");
        };
    }

    /**
     * Execution occurs at 00:05 local time on the day following logical closing date D.
     * ZonedDateTime.of handles DST gaps/overlaps deterministically in the account's IANA zone.
     */
    public Instant executionInstantAfterClose(LocalDate logicalClosingDate, ZoneId zone) {
        LocalDate runLocalDay = logicalClosingDate.plusDays(1);
        return ZonedDateTime.of(runLocalDay, RUN_OFFSET_AFTER_CLOSE, zone).toInstant();
    }

    private LocalDate nextMonthlyClosingAfter(LocalDate anchor, LocalDate todayLocal) {
        int anchorDay = anchor.getDayOfMonth();
        YearMonth currentYm = YearMonth.from(todayLocal);
        LocalDate candidate = currentYm.atDay(Math.min(anchorDay, currentYm.lengthOfMonth()));
        if (!candidate.isAfter(todayLocal)) {
            YearMonth nextYm = currentYm.plusMonths(1);
            candidate = nextYm.atDay(Math.min(anchorDay, nextYm.lengthOfMonth()));
        }
        return candidate;
    }

    public record ScheduleSlot(LocalDate anchorDate, LocalDate nextLogicalDate, Instant nextRunAt) {
        public static ScheduleSlot disabled() {
            return new ScheduleSlot(null, null, null);
        }
    }
}
