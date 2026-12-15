package com.generalform.ticket.sla;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.generalform.ticket.TicketPriority;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.ZoneId;
import java.util.EnumMap;
import java.util.Map;

@Component
@Slf4j
public class TicketSlaPolicyParser {

    private static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Kolkata");

    public TicketSlaPolicy parse(String schemaJson, ObjectMapper objectMapper) {
        if (schemaJson == null || schemaJson.isBlank()) return TicketSlaPolicy.disabled();
        try {
            Map<?, ?> schema = objectMapper.readValue(schemaJson, Map.class);
            Object rawConfig = schema.get("ticketConfig");
            if (!(rawConfig instanceof Map<?, ?> config)) return TicketSlaPolicy.disabled();
            Object rawSla = config.get("sla");
            if (!(rawSla instanceof Map<?, ?> sla)) return TicketSlaPolicy.disabled();

            boolean enabled = Boolean.TRUE.equals(sla.get("enabled"));
            boolean pauseWhileWaiting = !Boolean.FALSE.equals(sla.get("pauseWhileWaiting"));
            boolean businessHoursOnly = Boolean.TRUE.equals(sla.get("businessHoursOnly"));
            ZoneId zone = parseZone(sla.get("timezone"));
            Map<TicketPriority, TicketSlaPolicy.Target> targets = mergeTargets(sla.get("targets"));

            return TicketSlaPolicy.builder()
                    .enabled(enabled)
                    .pauseWhileWaiting(pauseWhileWaiting)
                    .businessHoursOnly(businessHoursOnly)
                    .timezone(zone)
                    .targets(targets)
                    .build();
        } catch (Exception ex) {
            log.warn("Invalid ticket SLA config; using disabled SLA defaults", ex);
            return TicketSlaPolicy.disabled();
        }
    }

    private Map<TicketPriority, TicketSlaPolicy.Target> mergeTargets(Object rawTargets) {
        Map<TicketPriority, TicketSlaPolicy.Target> defaults = TicketSlaPolicy.defaultTargets();
        Map<TicketPriority, TicketSlaPolicy.Target> merged = new EnumMap<>(TicketPriority.class);
        merged.putAll(defaults);
        if (!(rawTargets instanceof Map<?, ?> targetMap)) return merged;
        for (TicketPriority priority : TicketPriority.values()) {
            Object raw = targetMap.get(priority.name());
            if (!(raw instanceof Map<?, ?> value)) continue;
            TicketSlaPolicy.Target fallback = defaults.get(priority);
            int fr = positiveInt(value.get("firstResponseMinutes"), fallback.getFirstResponseMinutes());
            int res = positiveInt(value.get("resolutionMinutes"), fallback.getResolutionMinutes());
            merged.put(priority, TicketSlaPolicy.Target.builder().firstResponseMinutes(fr).resolutionMinutes(res).build());
        }
        return merged;
    }

    private int positiveInt(Object value, int fallback) {
        if (value instanceof Number number) {
            int v = number.intValue();
            return v > 0 ? v : fallback;
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                int v = Integer.parseInt(s.trim());
                return v > 0 ? v : fallback;
            } catch (NumberFormatException ignored) { }
        }
        return fallback;
    }

    private ZoneId parseZone(Object value) {
        if (value == null) return DEFAULT_ZONE;
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) return DEFAULT_ZONE;
        try {
            return ZoneId.of(text);
        } catch (Exception ex) {
            log.warn("Invalid SLA timezone '{}', using {}", text, DEFAULT_ZONE);
            return DEFAULT_ZONE;
        }
    }
}
