package com.generalform.ticket.sla;

import com.generalform.ticket.Ticket;
import com.generalform.ticket.TicketStatus;
import org.springframework.stereotype.Service;

import java.time.*;
import java.time.temporal.ChronoUnit;

@Service
public class TicketSlaCalculator {

    public LocalDateTime addMinutes(LocalDateTime start, int minutes, TicketSlaPolicy policy) {
        if (start == null) return null;
        if (!policy.isBusinessHoursOnly()) return start.plusMinutes(Math.max(0, minutes));
        return addBusinessMinutes(start, minutes, policy.getTimezone());
    }

    public long remainingMinutes(LocalDateTime dueAt, LocalDateTime now, Ticket ticket, TicketSlaPolicy policy) {
        if (dueAt == null || now == null) return 0;
        if (policy.isBusinessHoursOnly()) {
            if (isPaused(ticket, policy)) {
                return Math.max(0, businessMinutesBetween(ticket.getSlaPausedAt(), dueAt, policy.getTimezone()));
            }
            return Math.max(0, businessMinutesBetween(now, dueAt, policy.getTimezone()));
        }
        // elapsed mode: dueAt has already been extended when pause resumed; while paused, freeze by adding current pause duration.
        long extraPause = 0;
        if (policy.isPauseWhileWaiting() && ticket.getStatus() == TicketStatus.WAITING && ticket.getSlaPausedAt() != null && now.isAfter(ticket.getSlaPausedAt())) {
            extraPause = elapsedMinutes(ticket.getSlaPausedAt(), now, policy);
        }
        return Math.max(0, ChronoUnit.MINUTES.between(now, dueAt) + extraPause);
    }

    public long elapsedMinutes(LocalDateTime from, LocalDateTime to, TicketSlaPolicy policy) {
        if (from == null || to == null || !to.isAfter(from)) return 0;
        if (policy.isBusinessHoursOnly()) return Math.max(0, businessMinutesBetween(from, to, policy.getTimezone()));
        return Math.max(0, ChronoUnit.MINUTES.between(from, to));
    }

    public SlaState firstResponseState(Ticket ticket, TicketSlaPolicy policy, LocalDateTime now) {
        if (!policy.isEnabled() || ticket.getFirstResponseDueAt() == null) return SlaState.NOT_APPLICABLE;
        if (ticket.getFirstRespondedAt() != null) return SlaState.COMPLETED;
        if (isPaused(ticket, policy)) return SlaState.PAUSED;
        if (ticket.isSlaFirstResponseBreached() || isPastDue(ticket.getFirstResponseDueAt(), now, policy)) return SlaState.BREACHED;
        TicketSlaPolicy.Target target = policy.targetFor(ticket.getPriority());
        if (target != null && isAtRisk(ticket.getFirstResponseDueAt(), now, policy, target.getFirstResponseMinutes())) return SlaState.AT_RISK;
        return SlaState.RUNNING;
    }

    public SlaState resolutionState(Ticket ticket, TicketSlaPolicy policy, LocalDateTime now) {
        if (!policy.isEnabled() || ticket.getResolutionDueAt() == null) return SlaState.NOT_APPLICABLE;
        if (ticket.getStatus() == TicketStatus.RESOLVED || ticket.getStatus() == TicketStatus.CLOSED) return SlaState.COMPLETED;
        if (isPaused(ticket, policy)) return SlaState.PAUSED;
        if (ticket.isSlaResolutionBreached() || isPastDue(ticket.getResolutionDueAt(), now, policy)) return SlaState.BREACHED;
        TicketSlaPolicy.Target target = policy.targetFor(ticket.getPriority());
        if (target != null && isAtRisk(ticket.getResolutionDueAt(), now, policy, target.getResolutionMinutes())) return SlaState.AT_RISK;
        return SlaState.RUNNING;
    }

    public SlaState overallState(Ticket ticket, TicketSlaPolicy policy, LocalDateTime now) {
        SlaState first = firstResponseState(ticket, policy, now);
        SlaState resolution = resolutionState(ticket, policy, now);
        if (first == SlaState.BREACHED || resolution == SlaState.BREACHED) return SlaState.BREACHED;
        if (first == SlaState.AT_RISK || resolution == SlaState.AT_RISK) return SlaState.AT_RISK;
        if (first == SlaState.PAUSED || resolution == SlaState.PAUSED) return SlaState.PAUSED;
        if (first == SlaState.RUNNING || resolution == SlaState.RUNNING) return SlaState.RUNNING;
        if (first == SlaState.COMPLETED && resolution == SlaState.COMPLETED) return SlaState.COMPLETED;
        if (first == SlaState.COMPLETED || resolution == SlaState.COMPLETED) return SlaState.COMPLETED;
        return SlaState.NOT_APPLICABLE;
    }

    public boolean isPaused(Ticket ticket, TicketSlaPolicy policy) {
        return policy.isEnabled() && policy.isPauseWhileWaiting() && ticket.getStatus() == TicketStatus.WAITING && ticket.getSlaPausedAt() != null;
    }

    public long effectivePausedMinutes(Ticket ticket, LocalDateTime now) {
        long paused = ticketPausedMinutes(ticket);
        if (ticket.getSlaPausedAt() != null && now != null && now.isAfter(ticket.getSlaPausedAt())) {
            paused += ChronoUnit.MINUTES.between(ticket.getSlaPausedAt(), now);
        }
        return Math.max(0, paused);
    }

    private long ticketPausedMinutes(Ticket ticket) {
        return ticket.getSlaPausedMinutes() == null ? 0L : Math.max(0, ticket.getSlaPausedMinutes());
    }

    public boolean isPastDue(LocalDateTime dueAt, LocalDateTime now, TicketSlaPolicy policy) {
        if (dueAt == null || now == null) return false;
        if (!policy.isBusinessHoursOnly()) return now.isAfter(dueAt);
        return now.atZone(policy.getTimezone()).toInstant().isAfter(dueAt.atZone(policy.getTimezone()).toInstant());
    }

    private boolean isAtRisk(LocalDateTime dueAt, LocalDateTime now, TicketSlaPolicy policy, int targetMinutes) {
        if (dueAt == null || now == null || !now.isBefore(dueAt)) return false;
        long total = Math.max(1, targetMinutes);
        long remaining = policy.isBusinessHoursOnly()
                ? Math.max(0, businessMinutesBetween(now, dueAt, policy.getTimezone()))
                : Math.max(0, ChronoUnit.MINUTES.between(now, dueAt));
        return remaining * 100 < total * 20; // <20% remaining
    }

    LocalDateTime addBusinessMinutes(LocalDateTime startLocal, int minutes, ZoneId zone) {
        ZonedDateTime cursor = normalizeToBusinessStart(startLocal.atZone(zone), zone);
        int remaining = Math.max(0, minutes);
        while (remaining > 0) {
            ZonedDateTime endOfDay = cursor.withHour(18).withMinute(0).withSecond(0).withNano(0);
            long available = ChronoUnit.MINUTES.between(cursor, endOfDay);
            if (available <= 0) {
                cursor = nextBusinessDayStart(cursor, zone);
                continue;
            }
            if (remaining <= available) {
                cursor = cursor.plusMinutes(remaining);
                remaining = 0;
            } else {
                remaining -= (int) available;
                cursor = nextBusinessDayStart(cursor, zone);
            }
        }
        return cursor.withZoneSameInstant(zone).toLocalDateTime();
    }

    long businessMinutesBetween(LocalDateTime fromLocal, LocalDateTime toLocal, ZoneId zone) {
        ZonedDateTime from = fromLocal.atZone(zone);
        ZonedDateTime to = toLocal.atZone(zone);
        if (!to.isAfter(from)) return 0;
        ZonedDateTime cursor = normalizeToBusinessStart(from, zone);
        long total = 0;
        while (cursor.isBefore(to)) {
            ZonedDateTime endOfDay = cursor.withHour(18).withMinute(0).withSecond(0).withNano(0);
            ZonedDateTime limit = to.isBefore(endOfDay) ? to : endOfDay;
            if (limit.isAfter(cursor)) total += ChronoUnit.MINUTES.between(cursor, limit);
            cursor = nextBusinessDayStart(cursor, zone);
            if (!cursor.isBefore(to)) break;
        }
        return Math.max(0, total);
    }

    private ZonedDateTime normalizeToBusinessStart(ZonedDateTime value, ZoneId zone) {
        ZonedDateTime cursor = value.withZoneSameInstant(zone);
        while (isWeekend(cursor)) {
            cursor = cursor.plusDays(1).withHour(9).withMinute(0).withSecond(0).withNano(0);
        }
        ZonedDateTime dayStart = cursor.withHour(9).withMinute(0).withSecond(0).withNano(0);
        ZonedDateTime dayEnd = cursor.withHour(18).withMinute(0).withSecond(0).withNano(0);
        if (cursor.isBefore(dayStart)) return dayStart;
        if (!cursor.isBefore(dayEnd)) return nextBusinessDayStart(cursor, zone);
        return cursor;
    }

    private ZonedDateTime nextBusinessDayStart(ZonedDateTime value, ZoneId zone) {
        ZonedDateTime next = value.withZoneSameInstant(zone).plusDays(1).withHour(9).withMinute(0).withSecond(0).withNano(0);
        while (isWeekend(next)) next = next.plusDays(1);
        return next;
    }

    private boolean isWeekend(ZonedDateTime value) {
        DayOfWeek day = value.getDayOfWeek();
        return day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY;
    }
}
