package com.generalform.ticket.sla;

import com.generalform.ticket.Ticket;
import com.generalform.ticket.TicketPriority;
import com.generalform.ticket.TicketStatus;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

class TicketSlaCalculatorTest {

    private final TicketSlaCalculator calc = new TicketSlaCalculator();

    @Test
    void elapsedDeadlineCalculation() {
        TicketSlaPolicy policy = TicketSlaPolicy.builder().enabled(true).pauseWhileWaiting(true).businessHoursOnly(false)
                .timezone(java.time.ZoneId.of("Asia/Kolkata")).targets(TicketSlaPolicy.defaultTargets()).build();
        LocalDateTime start = LocalDateTime.of(2026, 1, 1, 10, 0);
        assertEquals(start.plusMinutes(15), calc.addMinutes(start, 15, policy));
        assertEquals(start.plusMinutes(120), calc.addMinutes(start, 120, policy));
    }

    @Test
    void businessHoursSkipsWeekend() {
        TicketSlaPolicy policy = TicketSlaPolicy.builder().enabled(true).pauseWhileWaiting(true).businessHoursOnly(true)
                .timezone(java.time.ZoneId.of("Asia/Kolkata")).targets(TicketSlaPolicy.defaultTargets()).build();
        LocalDateTime fridayLate = LocalDateTime.of(2026, 1, 2, 17, 30); // Friday
        LocalDateTime due = calc.addMinutes(fridayLate, 120, policy); // 30m Fri + 90m Mon
        assertEquals(LocalDateTime.of(2026, 1, 5, 10, 30), due);
    }

    @Test
    void statesCoverRunningPausedBreachedCompleted() {
        TicketSlaPolicy policy = TicketSlaPolicy.builder().enabled(true).pauseWhileWaiting(true).businessHoursOnly(false)
                .timezone(java.time.ZoneId.of("Asia/Kolkata")).targets(TicketSlaPolicy.defaultTargets()).build();
        LocalDateTime start = LocalDateTime.of(2026, 1, 1, 9, 0);
        Ticket ticket = Ticket.builder().priority(TicketPriority.HIGH).status(TicketStatus.OPEN)
                .createdAt(start).firstResponseDueAt(start.plusMinutes(60)).resolutionDueAt(start.plusMinutes(480)).build();
        assertEquals(SlaState.RUNNING, calc.overallState(ticket, policy, start.plusMinutes(10)));
        ticket.setStatus(TicketStatus.WAITING);
        ticket.setSlaPausedAt(start.plusMinutes(10));
        assertEquals(SlaState.PAUSED, calc.overallState(ticket, policy, start.plusMinutes(20)));
        ticket.setStatus(TicketStatus.OPEN);
        ticket.setSlaPausedAt(null);
        assertEquals(SlaState.BREACHED, calc.firstResponseState(ticket, policy, start.plusMinutes(61)));
        ticket.setFirstRespondedAt(start.plusMinutes(30));
        ticket.setSlaFirstResponseBreached(false);
        ticket.setStatus(TicketStatus.RESOLVED);
        assertEquals(SlaState.COMPLETED, calc.overallState(ticket, policy, start.plusMinutes(70)));
    }

    @Test
    void businessHoursRemainingFreezesWhileWaiting() {
        TicketSlaPolicy policy = TicketSlaPolicy.builder().enabled(true).pauseWhileWaiting(true).businessHoursOnly(true)
                .timezone(java.time.ZoneId.of("Asia/Kolkata")).targets(TicketSlaPolicy.defaultTargets()).build();
        LocalDateTime pausedAt = LocalDateTime.of(2026, 1, 2, 17, 30); // Friday
        LocalDateTime due = LocalDateTime.of(2026, 1, 5, 10, 30); // Monday
        Ticket ticket = Ticket.builder().priority(TicketPriority.HIGH).status(TicketStatus.WAITING)
                .createdAt(LocalDateTime.of(2026, 1, 2, 10, 0)).slaPausedAt(pausedAt)
                .firstResponseDueAt(due).resolutionDueAt(due).build();

        assertEquals(120, calc.remainingMinutes(due, LocalDateTime.of(2026, 1, 5, 12, 0), ticket, policy));
    }
}
