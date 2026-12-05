package com.generalform.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.audit.AuditEvent;
import org.springframework.boot.actuate.audit.listener.AuditApplicationEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SOX-compliant, tamper-evident audit trail.
 *
 * Every entry is chained to the previous one via a SHA-256 hash of the canonical
 * payload (index | actor | action | resource | resourceId | detail | ip | timestamp | previousHash).
 * The chain state is kept under a pessimistic write lock so concurrent appends cannot
 * interleave and break the chain.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuditTrailService {

    private final AuditTrailRepository auditRepository;
    private final AuditChainStateRepository chainStateRepository;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher eventPublisher;

    @Value("${app.compliance.audit.enabled:true}")
    private boolean auditEnabled;

    @Transactional
    public AuditEntry record(String actor, String action, String resource, String resourceId,
                             Object detail, String ipAddress) {
        if (!auditEnabled) {
            return null;
        }
        AuditChainState state = chainStateRepository.findSingletonLocked().orElseGet(() -> {
            AuditChainState created = new AuditChainState();
            created.setId(0);
            created.setLastIndex(0L);
            created.setLastHash(null);
            return created;
        });

        long index = (state.getLastIndex() == null ? 0L : state.getLastIndex()) + 1L;
        String detailJson = detail == null ? null : toJson(detail);
        // DATETIME2(7) stores 100ns precision, so truncate to microseconds: the value
        // hashed is byte-identical to the value persisted (no SQL-side rounding).
        LocalDateTime createdAt = LocalDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        String payload = canonicalPayload(index, actor, action, resource, resourceId, detailJson, ipAddress,
                state.getLastHash(), createdAt);
        String hash = sha256(payload);

        AuditEntry entry = AuditEntry.builder()
                .entryIndex(index)
                .actor(actor)
                .action(action)
                .resource(resource)
                .resourceId(resourceId)
                .detail(detailJson)
                .ipAddress(ipAddress)
                .previousHash(state.getLastHash())
                .hash(hash)
                .createdAt(createdAt)
                .build();
        entry = auditRepository.save(entry);

        state.setLastHash(hash);
        state.setLastIndex(index);
        chainStateRepository.save(state);

        Map<String, Object> eventData = new LinkedHashMap<>();
        eventData.put("action", action);
        eventData.put("resource", resource);
        eventData.put("resourceId", resourceId);
        eventData.put("hash", hash);
        eventPublisher.publishEvent(new AuditApplicationEvent(
                new AuditEvent(actor, action, eventData)));
        return entry;
    }

    @Transactional(readOnly = true)
    public Page<AuditEntry> search(String actor, String action, Pageable pageable) {
        return auditRepository.search(actor, action, pageable);
    }

    /**
     * Recomputes the hash chain over all entries and reports whether the trail is intact.
     * Broken links indicate tampering (SOX evidence-preservation check).
     */
    @Transactional(readOnly = true)
    public Map<String, Object> verifyChain() {
        List<AuditEntry> entries = auditRepository.findAllByOrderByEntryIndexAsc();
        String previousHash = null;
        long brokenAt = -1L;
        for (AuditEntry entry : entries) {
            String expected = sha256(canonicalPayload(
                    entry.getEntryIndex(), entry.getActor(), entry.getAction(), entry.getResource(),
                    entry.getResourceId(), entry.getDetail(), entry.getIpAddress(), previousHash,
                    entry.getCreatedAt()));
            if (!expected.equals(entry.getHash())) {
                brokenAt = entry.getEntryIndex();
                break;
            }
            previousHash = entry.getHash();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("valid", brokenAt < 0L);
        result.put("verifiedEntries", entries.size());
        result.put("brokenAtIndex", brokenAt);
        return result;
    }

    private String canonicalPayload(long index, String actor, String action, String resource,
                                    String resourceId, String detail, String ipAddress,
                                    String previousHash, LocalDateTime createdAt) {
        return index + "|" + safe(actor) + "|" + safe(action) + "|" + safe(resource) + "|" + safe(resourceId)
                + "|" + safe(detail) + "|" + safe(ipAddress) + "|" + createdAt + "|" + safe(previousHash);
    }

    private String toJson(Object detail) {
        try {
            return objectMapper.writeValueAsString(detail);
        } catch (JsonProcessingException e) {
            return String.valueOf(detail);
        }
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    public static String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(64);
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
