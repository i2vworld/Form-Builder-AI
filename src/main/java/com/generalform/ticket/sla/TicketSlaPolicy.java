package com.generalform.ticket.sla;

import com.generalform.ticket.TicketPriority;
import lombok.Builder;
import lombok.Value;

import java.time.ZoneId;
import java.util.EnumMap;
import java.util.Map;

@Value
@Builder
public class TicketSlaPolicy {
    boolean enabled;
    boolean pauseWhileWaiting;
    boolean businessHoursOnly;
    ZoneId timezone;
    Map<TicketPriority, Target> targets;

    @Value
    @Builder
    public static class Target {
        int firstResponseMinutes;
        int resolutionMinutes;
    }

    public Target targetFor(TicketPriority priority) {
        if (targets == null) return null;
        return targets.get(priority == null ? TicketPriority.MEDIUM : priority);
    }

    public static Map<TicketPriority, Target> defaultTargets() {
        Map<TicketPriority, Target> map = new EnumMap<>(TicketPriority.class);
        map.put(TicketPriority.LOW, Target.builder().firstResponseMinutes(480).resolutionMinutes(2880).build());
        map.put(TicketPriority.MEDIUM, Target.builder().firstResponseMinutes(240).resolutionMinutes(1440).build());
        map.put(TicketPriority.HIGH, Target.builder().firstResponseMinutes(60).resolutionMinutes(480).build());
        map.put(TicketPriority.URGENT, Target.builder().firstResponseMinutes(15).resolutionMinutes(120).build());
        return map;
    }

    public static TicketSlaPolicy disabled() {
        return TicketSlaPolicy.builder()
                .enabled(false)
                .pauseWhileWaiting(true)
                .businessHoursOnly(false)
                .timezone(ZoneId.of("Asia/Kolkata"))
                .targets(defaultTargets())
                .build();
    }
}
