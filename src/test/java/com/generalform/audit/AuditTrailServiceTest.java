package com.generalform.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.actuate.audit.listener.AuditApplicationEvent;
import org.springframework.context.ApplicationEventPublisher;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuditTrailServiceTest {

    @Mock
    private AuditTrailRepository auditRepository;

    @Mock
    private AuditChainStateRepository chainStateRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private AuditTrailService service;

    @BeforeEach
    void setUp() {
        service = new AuditTrailService(auditRepository, chainStateRepository,
                new ObjectMapper(), eventPublisher);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "auditEnabled", true);
    }

    @Test
    @DisplayName("consecutive entries are hash-chained via previousHash")
    void entriesAreChained() {
        AuditChainState state = new AuditChainState();
        state.setId(0);
        state.setLastIndex(0L);
        state.setLastHash(null);
        when(chainStateRepository.findSingletonLocked()).thenReturn(Optional.of(state));
        when(auditRepository.save(any(AuditEntry.class))).thenAnswer(inv -> inv.getArgument(0));

        service.record("admin", "FORM_CREATE", "FormTemplate", "11111111-1111-1111-1111-111111111111",
                Map.of("name", "Kyc"), "10.0.0.1");
        service.record("admin", "FORM_UPDATE", "FormTemplate", "11111111-1111-1111-1111-111111111111",
                Map.of("name", "Kyc v2"), "10.0.0.1");

        ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditRepository, times(2)).save(captor.capture());
        List<AuditEntry> saved = captor.getAllValues();

        assertThat(saved).hasSize(2);
        assertThat(saved.get(0).getEntryIndex()).isEqualTo(1L);
        assertThat(saved.get(1).getEntryIndex()).isEqualTo(2L);
        assertThat(saved.get(0).getPreviousHash()).isNull();
        assertThat(saved.get(1).getPreviousHash()).isEqualTo(saved.get(0).getHash());
        assertThat(saved.get(1).getHash()).isNotEqualTo(saved.get(0).getHash());
    }

    @Test
    @DisplayName("verifyChain reports an intact trail as valid")
    void verifyIntactChain() {
        LocalDateTime ts = LocalDateTime.now();
        String h1 = hash(1L, "admin", "A", "R", "id", "d", null, ts, null);
        String h2 = hash(2L, "admin", "B", "R", "id", "d", null, ts, h1);
        AuditEntry e1 = entry(1L, "admin", "A", null, h1, ts);
        AuditEntry e2 = entry(2L, "admin", "B", h1, h2, ts);
        when(auditRepository.findAllByOrderByEntryIndexAsc()).thenReturn(List.of(e1, e2));

        Map<String, Object> result = service.verifyChain();
        assertThat(result.get("valid")).isEqualTo(true);
        assertThat(result.get("verifiedEntries")).isEqualTo(2);
    }

    @Test
    @DisplayName("verifyChain detects a tampered entry")
    void verifyDetectsTampering() {
        LocalDateTime ts = LocalDateTime.now();
        String h1 = hash(1L, "admin", "A", "R", "id", "d", null, ts, null);
        String h2 = hash(2L, "admin", "B", "R", "id", "d", null, ts, h1);
        AuditEntry e1 = entry(1L, "admin", "A", null, h1, ts);
        AuditEntry e2 = entry(2L, "admin", "B", h1, h2, ts);
        e2.setHash(AuditTrailService.sha256("forged")); // tamper
        when(auditRepository.findAllByOrderByEntryIndexAsc()).thenReturn(List.of(e1, e2));

        Map<String, Object> result = service.verifyChain();
        assertThat(result.get("valid")).isEqualTo(false);
        assertThat(result.get("brokenAtIndex")).isEqualTo(2L);
    }

    @Test
    @DisplayName("audit events are published for the actuator auditevents endpoint")
    void publishesEvents() {
        AuditChainState state = new AuditChainState();
        state.setId(0);
        state.setLastIndex(0L);
        when(chainStateRepository.findSingletonLocked()).thenReturn(Optional.of(state));
        when(auditRepository.save(any(AuditEntry.class))).thenAnswer(inv -> inv.getArgument(0));

        service.record("admin", "FORM_CREATE", "FormTemplate", null, Map.of(), "127.0.0.1");

        verify(eventPublisher).publishEvent(any(AuditApplicationEvent.class));
    }

    private AuditEntry entry(long index, String actor, String action, String prev, String hash, LocalDateTime ts) {
        return AuditEntry.builder()
                .entryIndex(index)
                .actor(actor)
                .action(action)
                .resource("R")
                .resourceId("id")
                .detail("d")
                .previousHash(prev)
                .hash(hash)
                .createdAt(ts)
                .build();
    }

    private static String hash(long index, String actor, String action, String resource, String resourceId,
                               String detail, String ip, LocalDateTime ts, String previousHash) {
        java.util.function.Function<String, String> nvl = s -> s == null ? "" : s;
        String canonical = index + "|" + nvl.apply(actor) + "|" + nvl.apply(action) + "|" + nvl.apply(resource)
                + "|" + nvl.apply(resourceId) + "|" + nvl.apply(detail) + "|" + nvl.apply(ip)
                + "|" + ts + "|" + nvl.apply(previousHash);
        return AuditTrailService.sha256(canonical);
    }
}
