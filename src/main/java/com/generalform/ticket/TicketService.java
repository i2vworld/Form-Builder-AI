package com.generalform.ticket;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.generalform.entity.FormSubmission;
import com.generalform.entity.FormTemplate;
import com.generalform.repository.FormSubmissionRepository;
import com.generalform.repository.FormTemplateRepository;
import com.generalform.security.AppUser;
import com.generalform.security.UserRepository;
import com.generalform.ticket.dto.*;
import com.generalform.ticket.sla.SlaState;
import com.generalform.ticket.sla.TicketSlaCalculator;
import com.generalform.ticket.sla.TicketSlaPolicy;
import com.generalform.ticket.sla.TicketSlaPolicyParser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class TicketService {

    private final TicketRepository ticketRepository;
    private final TicketCommentRepository commentRepository;
    private final TicketHistoryRepository historyRepository;
    private final FormTemplateRepository formTemplateRepository;
    private final FormSubmissionRepository submissionRepository;
    private final UserRepository userRepository;
    private final TicketSlaPolicyParser slaPolicyParser;
    private final TicketSlaCalculator slaCalculator;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Transactional(readOnly = true)
    public List<TicketResponse> list(UUID formTemplateId, UUID submissionId, TicketStatus status,
                                     TicketPriority priority, String search, SlaState slaStatus) {
        List<Ticket> tickets;
        if (submissionId != null) {
            tickets = ticketRepository.findBySubmissionIdOrderByCreatedAtDesc(submissionId);
        } else if (formTemplateId != null) {
            tickets = ticketRepository.findByFormTemplateIdOrderByCreatedAtDesc(formTemplateId);
        } else {
            tickets = ticketRepository.findAllByOrderByCreatedAtDesc();
        }
        Authentication authentication = authenticatedUser();
        if (authentication != null && !isSupportStaff(authentication)) {
            if (authentication.getPrincipal() instanceof AppUser user) {
                tickets = tickets.stream().filter(ticket -> isRequesterTicket(ticket, user)).toList();
            } else {
                tickets = List.of();
            }
        }
        String normalizedSearch = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        Map<UUID, TicketSlaPolicy> policies = new HashMap<>();
        LocalDateTime now = now();
        return tickets.stream()
            .filter(ticket -> status == null || ticket.getStatus() == status)
            .filter(ticket -> priority == null || ticket.getPriority() == priority)
            .filter(ticket -> normalizedSearch.isBlank() || searchable(ticket).contains(normalizedSearch))
            .filter(ticket -> slaStatus == null || slaCalculator.overallState(ticket, policyFor(ticket, policies), now) == slaStatus)
            .map(ticket -> toResponse(ticket, policyFor(ticket, policies), now))
            .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public TicketResponse get(UUID id) {
        Ticket ticket = findTicket(id);
        requireTicketAccess(ticket);
        return toResponse(ticket, policyFor(ticket), now());
    }

    /** Starts SLA for an existing ticket that was created before SLA was enabled on its form. */
    public TicketResponse applySla(UUID id) {
        requireSupportStaff();
        Ticket ticket = findTicket(id);
        TicketSlaPolicy policy = policyFor(ticket);
        if (!policy.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "SLA is not enabled for this ticket's form");
        }
        if (ticket.getFirstResponseDueAt() != null || ticket.getResolutionDueAt() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "SLA is already initialized for this ticket");
        }

        LocalDateTime startedAt = now();
        applySlaOnCreate(ticket, policy, startedAt);
        if (ticket.getStatus() == TicketStatus.WAITING && policy.isPauseWhileWaiting()) {
            ticket.setSlaPausedAt(startedAt);
            record(ticket.getId(), "SLA_PAUSED", "slaPausedAt", null, display(startedAt));
        }
        ticket = ticketRepository.saveAndFlush(ticket);
        record(ticket.getId(), "SLA_APPLIED", "startedAt", null, display(startedAt));
        record(ticket.getId(), "SLA_STARTED", "resolutionDueAt", null, display(ticket.getResolutionDueAt()));
        record(ticket.getId(), "SLA_STARTED", "firstResponseDueAt", null, display(ticket.getFirstResponseDueAt()));
        return toResponse(ticket, policy, startedAt);
    }

    public TicketResponse create(TicketCreateRequest request) {
        FormTemplate template = formTemplateRepository.findById(request.getFormTemplateId())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Form template not found: " + request.getFormTemplateId()));
        if (request.getSubmissionId() != null && submissionRepository
                .findByIdAndFormTemplateId(request.getSubmissionId(), request.getFormTemplateId()).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Submission not found for the selected form");
        }

        TicketSlaPolicy policy = slaPolicyParser.parse(template.getSchemaJson(), objectMapper);
        TicketPriority priority = request.getPriority() == null ? TicketPriority.MEDIUM : request.getPriority();
        String requesterName = trimToNull(request.getRequesterName());
        String requesterEmail = trimToNull(request.getRequesterEmail());
        Authentication authentication = authenticatedUser();
        if (authentication != null && !isSupportStaff(authentication) && authentication.getPrincipal() instanceof AppUser user) {
            requesterName = trimToNull(user.getFullName()) != null ? user.getFullName() : user.getUsername();
            requesterEmail = trimToNull(user.getEmail()) != null ? user.getEmail() : user.getUsername();
        }
        String ticketNumber = "TKT-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase(Locale.ROOT);
        LocalDateTime createdAt = now();
        Ticket ticket = Ticket.builder()
            .ticketNumber(ticketNumber)
            .formTemplateId(request.getFormTemplateId())
            .submissionId(request.getSubmissionId())
            .title(request.getTitle().trim())
            .description(trimToNull(request.getDescription()))
            .category(trimToNull(request.getCategory()))
            .priority(priority)
            .requesterName(requesterName)
            .requesterEmail(requesterEmail)
            .dueAt(request.getDueAt())
            .createdBy(currentActor())
            .build();
        applySlaOnCreate(ticket, policy, createdAt);
        ticket = ticketRepository.saveAndFlush(ticket);
        record(ticket.getId(), "CREATED", null, null, ticket.getTitle());
        if (policy.isEnabled() && ticket.getFirstResponseDueAt() != null) {
            record(ticket.getId(), "SLA_STARTED", "resolutionDueAt", null, display(ticket.getResolutionDueAt()));
            record(ticket.getId(), "SLA_STARTED", "firstResponseDueAt", null, display(ticket.getFirstResponseDueAt()));
        }
        return toResponse(ticket, policy, createdAt);
    }

    /** Creates at most one ticket for a submission when the form opted into auto-ticketing. */
    public void createAutomaticIfConfigured(FormTemplate template, FormSubmission submission) {
        try {
            Map<String, Object> schema = objectMapper.readValue(
                template.getSchemaJson() == null ? "{}" : template.getSchemaJson(),
                new TypeReference<Map<String, Object>>() {});
            Object rawConfig = schema.get("ticketConfig");
            if (!(rawConfig instanceof Map<?, ?> config)
                    || !Boolean.TRUE.equals(config.get("enabled"))
                    || !Boolean.TRUE.equals(config.get("autoCreate"))) {
                return;
            }
            if (ticketRepository.existsBySubmissionId(submission.getId())) return;

            Map<String, Object> data = objectMapper.readValue(
                submission.getSubmissionData() == null ? "{}" : submission.getSubmissionData(),
                new TypeReference<Map<String, Object>>() {});
            String title = valueForField(data, config.get("titleFieldId"));
            if (title == null) title = "New " + template.getName() + " submission";
            String requesterName = valueForField(data, config.get("requesterNameFieldId"));
            if (requesterName == null) requesterName = trimToNull(submission.getSubmittedBy());
            String requesterEmail = valueForField(data, config.get("requesterEmailFieldId"));
            if (requesterEmail != null && !requesterEmail.contains("@")) requesterEmail = null;

            TicketPriority priority = TicketPriority.MEDIUM;
            try {
                String configuredPriority = valueForField(config, "defaultPriority");
                if (configuredPriority != null) priority = TicketPriority.valueOf(configuredPriority.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) { }

            create(TicketCreateRequest.builder()
                .formTemplateId(template.getId())
                .submissionId(submission.getId())
                .title(title)
                .description("Automatically created from a form submission.")
                .category(valueForField(config, "defaultCategory"))
                .priority(priority)
                .requesterName(requesterName)
                .requesterEmail(requesterEmail)
                .build());
        } catch (Exception ex) {
            log.warn("Unable to auto-create a ticket for submission {}", submission.getId(), ex);
        }
    }

    public TicketResponse update(UUID id, TicketUpdateRequest request) {
        requireSupportStaff();
        Ticket ticket = findTicket(id);
        TicketSlaPolicy policy = policyFor(ticket);
        TicketPriority oldPriority = ticket.getPriority();
        updateField(ticket, "title", ticket.getTitle(), request.getTitle(), Ticket::setTitle, value -> value == null ? null : value.trim());
        updateField(ticket, "description", ticket.getDescription(), trimToNull(request.getDescription()), Ticket::setDescription, value -> value);
        updateField(ticket, "category", ticket.getCategory(), trimToNull(request.getCategory()), Ticket::setCategory, value -> value);
        updateField(ticket, "priority", ticket.getPriority(), request.getPriority(), Ticket::setPriority, value -> value);
        updateField(ticket, "requesterName", ticket.getRequesterName(), trimToNull(request.getRequesterName()), Ticket::setRequesterName, value -> value);
        updateField(ticket, "requesterEmail", ticket.getRequesterEmail(), trimToNull(request.getRequesterEmail()), Ticket::setRequesterEmail, value -> value);
        // dueAt remains a manual compatibility field only when SLA is not enabled.
        TicketSlaPolicy policyNow = policy;
        if (!policyNow.isEnabled()) {
            updateField(ticket, "dueAt", ticket.getDueAt(), request.getDueAt(), Ticket::setDueAt, value -> value);
        }
        if (request.getPriority() != null && request.getPriority() != oldPriority) {
            recalculateFutureSlaDeadlines(ticket, oldPriority, request.getPriority(), policy, now());
        }
        return toResponse(ticketRepository.save(ticket), policy, now());
    }

    public TicketResponse changeStatus(UUID id, TicketStatus nextStatus) {
        Ticket ticket = findTicket(id);
        requireTicketAccess(ticket);
        Authentication authentication = authenticatedUser();
        boolean supportStaff = authentication == null || isSupportStaff(authentication);
        if (!supportStaff && !isReopenRequest(ticket, nextStatus)) {
            throw new AccessDeniedException("Support staff access required for this action.");
        }
        TicketSlaPolicy policy = policyFor(ticket);
        TicketStatus current = ticket.getStatus();
        if (current == nextStatus) return toResponse(ticket, policy, now());
        if (!isAllowedTransition(current, nextStatus)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Cannot change ticket status from " + current + " to " + nextStatus);
        }
        LocalDateTime now = now();
        // Capture an overdue SLA before a transition to WAITING/RESOLVED/CLOSED can hide it.
        evaluateBreaches(ticket, policy, now, "SLA_SYSTEM");
        handleSlaPauseTransition(ticket, policy, current, nextStatus, now);
        ticket.setStatus(nextStatus);
        if (nextStatus == TicketStatus.RESOLVED && ticket.getResolvedAt() == null) ticket.setResolvedAt(now);
        if (nextStatus == TicketStatus.CLOSED) {
            ticket.setClosedAt(now);
            // preserve original resolvedAt; do not fabricate resolution timestamp on close
        }
        if (nextStatus == TicketStatus.OPEN || nextStatus == TicketStatus.IN_PROGRESS || nextStatus == TicketStatus.WAITING) {
            ticket.setClosedAt(null);
            if (ticket.getResolvedAt() != null) ticket.setResolvedAt(null);
        }
        evaluateBreaches(ticket, policy, now, "SLA_SYSTEM");
        ticket = ticketRepository.save(ticket);
        record(ticket.getId(), "STATUS_CHANGED", "status", current.name(), nextStatus.name());
        return toResponse(ticket, policy, now);
    }

    public TicketResponse assign(UUID id, String assignedTo) {
        requireSupportStaff();
        Ticket ticket = findTicket(id);
        String next = trimToNull(assignedTo);
        String old = ticket.getAssignedTo();
        if (Objects.equals(old, next)) return toResponse(ticket, policyFor(ticket), now());
        requireExistingAssignee(next);
        ticket.setAssignedTo(next);
        ticket = ticketRepository.save(ticket);
        record(ticket.getId(), "ASSIGNMENT_CHANGED", "assignedTo", old, next);
        return toResponse(ticket, policyFor(ticket), now());
    }

    public TicketResponse escalate(UUID id, TicketEscalationRequest request) {
        requireSupportStaff();
        Ticket ticket = findTicket(id);
        String next = trimToNull(request == null ? null : request.getAssignedTo());
        if (next == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escalation target is required");
        }
        String old = trimToNull(ticket.getAssignedTo());
        if (Objects.equals(old, next)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Escalation target must be different from the current owner");
        }
        requireExistingAssignee(next);

        TicketSlaPolicy policy = policyFor(ticket);
        LocalDateTime now = now();
        ticket.setAssignedTo(next);
        ticket = ticketRepository.saveAndFlush(ticket);
        record(ticket.getId(), "ESCALATED", "assignedTo", old, next);

        String reason = trimToNull(request.getReason());
        String message = "Escalated from " + (old == null ? "Unassigned" : old) + " to " + next
            + (reason == null ? "" : ": " + reason);
        TicketComment comment = commentRepository.save(TicketComment.builder()
            .ticketId(ticket.getId())
            .author(currentActor())
            .message(message)
            .internalNote(true)
            .build());
        record(ticket.getId(), "COMMENT_ADDED", "internalNote", null, Boolean.toString(comment.isInternalNote()));
        maybeRecordFirstResponse(ticket, policy, comment.getAuthor(), true, now);
        ticket = ticketRepository.save(ticket);
        return toResponse(ticket, policy, now);
    }

    @Transactional(readOnly = true)
    public List<TicketCommentResponse> comments(UUID id) {
        requireTicketAccess(findTicket(id));
        boolean canSeeInternal = canUseInternalNotes();
        return commentRepository.findByTicketIdOrderByCreatedAtAsc(id).stream()
            .filter(comment -> canSeeInternal || !comment.isInternalNote())
            .map(this::toResponse)
            .toList();
    }

    public TicketCommentResponse addComment(UUID id, TicketCommentRequest request) {
        Ticket ticket = findTicket(id);
        requireTicketAccess(ticket);
        TicketSlaPolicy policy = policyFor(ticket);
        boolean internalNote = request.isInternalNote() && canUseInternalNotes();
        String actor = currentActor();
        if (authenticatedUser() == null && !internalNote) {
            String claimedAuthor = trimToNull(request.getAuthorName());
            if (claimedAuthor != null) actor = claimedAuthor;
        }
        TicketComment comment = TicketComment.builder()
            .ticketId(id)
            .author(actor)
            .message(request.getMessage().trim())
            .internalNote(internalNote)
            .build();
        comment = commentRepository.save(comment);
        recordSystem(id, actor, "COMMENT_ADDED", "internalNote", null, Boolean.toString(comment.isInternalNote()));
        maybeRecordFirstResponse(ticket, policy, actor, comment.isInternalNote(), now());
        ticketRepository.save(ticket);
        return toResponse(comment);
    }

    @Transactional(readOnly = true)
    public List<TicketHistoryResponse> history(UUID id) {
        requireTicketAccess(findTicket(id));
        boolean fullHistory = canUseInternalNotes();
        return historyRepository.findByTicketIdOrderByCreatedAtAsc(id).stream()
            .filter(item -> fullHistory || isRequesterVisibleAction(item.getAction()))
            .map(this::toResponse)
            .toList();
    }

    public void deleteForForm(UUID formTemplateId) {
        ticketRepository.deleteByFormTemplateId(formTemplateId);
    }

    public void deleteForSubmission(UUID submissionId) {
        ticketRepository.deleteBySubmissionId(submissionId);
    }

    @Scheduled(fixedDelayString = "${app.sla.evaluator.fixed-delay-ms:60000}")
    public void evaluateSlaBreaches() {
        try {
            LocalDateTime now = now();
            for (Ticket ticket : ticketRepository.findAll()) {
                if (ticket.getStatus() == TicketStatus.RESOLVED || ticket.getStatus() == TicketStatus.CLOSED) continue;
                TicketSlaPolicy policy = policyFor(ticket);
                if (!policy.isEnabled()) continue;
                boolean changed = evaluateBreaches(ticket, policy, now, "SLA_SYSTEM");
                if (changed) ticketRepository.save(ticket);
            }
        } catch (Exception ex) {
            log.error("SLA evaluator failed", ex);
        }
    }

    private void applySlaOnCreate(Ticket ticket, TicketSlaPolicy policy, LocalDateTime createdAt) {
        if (!policy.isEnabled()) return;
        TicketSlaPolicy.Target target = policy.targetFor(ticket.getPriority());
        if (target == null) return;
        ticket.setFirstResponseDueAt(slaCalculator.addMinutes(createdAt, target.getFirstResponseMinutes(), policy));
        ticket.setResolutionDueAt(slaCalculator.addMinutes(createdAt, target.getResolutionMinutes(), policy));
        ticket.setDueAt(ticket.getResolutionDueAt()); // compatibility field mirrors SLA resolution target
        ticket.setSlaPausedMinutes(0);
    }

    private void maybeRecordFirstResponse(Ticket ticket, TicketSlaPolicy policy, String actor, boolean internalNote, LocalDateTime now) {
        if (!policy.isEnabled() || ticket.getFirstRespondedAt() != null) return;
        if (!isQualifyingFirstResponseActor(actor, internalNote)) return;
        ticket.setFirstRespondedAt(now);
        record(ticket.getId(), "FIRST_RESPONSE_RECORDED", "firstRespondedAt", null, display(now));
    }

    private boolean isQualifyingFirstResponseActor(String actor, boolean internalNote) {
        if (actor == null || actor.isBlank() || "SLA_SYSTEM".equalsIgnoreCase(actor)) return false;
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        boolean authenticated = authentication != null && authentication.isAuthenticated()
                && !"anonymousUser".equals(authentication.getPrincipal());
        if (authenticated) {
            boolean staff = authentication.getAuthorities().stream().map(a -> a.getAuthority())
                    .anyMatch(a -> "ROLE_ADMIN".equals(a) || "ROLE_ANALYST".equals(a) || "ROLE_AUDITOR".equals(a));
            return staff;
        }
        // Default/no-auth mode uses internal comments as support actions in ticket workspace.
        return internalNote;
    }

    private void handleSlaPauseTransition(Ticket ticket, TicketSlaPolicy policy, TicketStatus from, TicketStatus to, LocalDateTime now) {
        if (!policy.isEnabled() || !policy.isPauseWhileWaiting()) return;
        if (to == TicketStatus.WAITING && from != TicketStatus.WAITING && ticket.getSlaPausedAt() == null) {
            ticket.setSlaPausedAt(now);
            record(ticket.getId(), "SLA_PAUSED", "slaPausedAt", null, display(now));
            return;
        }
        if (from == TicketStatus.WAITING && to != TicketStatus.WAITING && ticket.getSlaPausedAt() != null) {
            long pausedMinutes = slaCalculator.elapsedMinutes(ticket.getSlaPausedAt(), now, policy);
            int total = (ticket.getSlaPausedMinutes() == null ? 0 : ticket.getSlaPausedMinutes()) + (int) Math.min(Integer.MAX_VALUE, pausedMinutes);
            ticket.setSlaPausedMinutes(total);
            if (ticket.getFirstRespondedAt() == null && ticket.getFirstResponseDueAt() != null) {
                LocalDateTime oldDue = ticket.getFirstResponseDueAt();
                LocalDateTime nextDue = slaCalculator.addMinutes(oldDue, (int) pausedMinutes, policy);
                if (!oldDue.equals(nextDue)) {
                    ticket.setFirstResponseDueAt(nextDue);
                    record(ticket.getId(), "SLA_RESUMED", "firstResponseDueAt", display(oldDue), display(nextDue));
                }
            }
            if (ticket.getResolutionDueAt() != null) {
                LocalDateTime oldDue = ticket.getResolutionDueAt();
                LocalDateTime nextDue = slaCalculator.addMinutes(oldDue, (int) pausedMinutes, policy);
                if (!oldDue.equals(nextDue)) {
                    ticket.setResolutionDueAt(nextDue);
                    ticket.setDueAt(nextDue);
                    record(ticket.getId(), "SLA_RESUMED", "resolutionDueAt", display(oldDue), display(nextDue));
                }
            }
            record(ticket.getId(), "SLA_RESUMED", "slaPausedMinutes", display(Math.max(0, total - (int) pausedMinutes)), display(total));
            ticket.setSlaPausedAt(null);
        }
    }

    private void recalculateFutureSlaDeadlines(Ticket ticket, TicketPriority oldPriority, TicketPriority newPriority, TicketSlaPolicy policy, LocalDateTime now) {
        // Safe recalc only for elapsed-time mode; business-hours recalculation is not applied to avoid silent wrong deadlines.
        if (!policy.isEnabled() || policy.isBusinessHoursOnly()) return;
        if (ticket.getStatus() == TicketStatus.RESOLVED || ticket.getStatus() == TicketStatus.CLOSED) return;
        if (slaCalculator.isPaused(ticket, policy)) return;
        TicketSlaPolicy.Target oldTarget = policy.targetFor(oldPriority);
        TicketSlaPolicy.Target newTarget = policy.targetFor(newPriority);
        if (oldTarget == null || newTarget == null) return;
        if (ticket.getFirstRespondedAt() == null && ticket.getFirstResponseDueAt() != null && !ticket.isSlaFirstResponseBreached()
                && !slaCalculator.isPastDue(ticket.getFirstResponseDueAt(), now, policy)) {
            long remaining = Math.max(0, ChronoUnit.MINUTES.between(now, ticket.getFirstResponseDueAt()));
            long elapsed = Math.max(0, oldTarget.getFirstResponseMinutes() - remaining);
            LocalDateTime nextDue = now.plusMinutes(Math.max(0, newTarget.getFirstResponseMinutes() - elapsed));
            LocalDateTime oldDue = ticket.getFirstResponseDueAt();
            if (!oldDue.equals(nextDue)) {
                ticket.setFirstResponseDueAt(nextDue);
                record(ticket.getId(), "SLA_RECALCULATED", "firstResponseDueAt", display(oldDue), display(nextDue));
            }
        }
        if (ticket.getResolutionDueAt() != null && !ticket.isSlaResolutionBreached()
                && !slaCalculator.isPastDue(ticket.getResolutionDueAt(), now, policy)) {
            long remaining = Math.max(0, ChronoUnit.MINUTES.between(now, ticket.getResolutionDueAt()));
            long elapsed = Math.max(0, oldTarget.getResolutionMinutes() - remaining);
            LocalDateTime nextDue = now.plusMinutes(Math.max(0, newTarget.getResolutionMinutes() - elapsed));
            LocalDateTime oldDue = ticket.getResolutionDueAt();
            if (!oldDue.equals(nextDue)) {
                ticket.setResolutionDueAt(nextDue);
                ticket.setDueAt(nextDue);
                record(ticket.getId(), "SLA_RECALCULATED", "resolutionDueAt", display(oldDue), display(nextDue));
            }
        }
    }

    private boolean evaluateBreaches(Ticket ticket, TicketSlaPolicy policy, LocalDateTime now, String actor) {
        if (!policy.isEnabled() || ticket.getStatus() == TicketStatus.RESOLVED || ticket.getStatus() == TicketStatus.CLOSED) return false;
        if (policy.isPauseWhileWaiting() && ticket.getStatus() == TicketStatus.WAITING) return false;
        boolean changed = false;
        if (ticket.getFirstRespondedAt() == null && ticket.getFirstResponseDueAt() != null && !ticket.isSlaFirstResponseBreached()
                && slaCalculator.isPastDue(ticket.getFirstResponseDueAt(), now, policy)) {
            ticket.setSlaFirstResponseBreached(true);
            ticket.setSlaBreachedAt(now);
            recordSystem(ticket.getId(), actor, "SLA_FIRST_RESPONSE_BREACHED", "firstResponseDueAt", display(ticket.getFirstResponseDueAt()), display(now));
            changed = true;
        }
        if (ticket.getResolutionDueAt() != null && !ticket.isSlaResolutionBreached() && slaCalculator.isPastDue(ticket.getResolutionDueAt(), now, policy)) {
            ticket.setSlaResolutionBreached(true);
            ticket.setSlaBreachedAt(now);
            recordSystem(ticket.getId(), actor, "SLA_RESOLUTION_BREACHED", "resolutionDueAt", display(ticket.getResolutionDueAt()), display(now));
            changed = true;
        }
        return changed;
    }

    private TicketSlaPolicy policyFor(Ticket ticket) {
        FormTemplate template = formTemplateRepository.findById(ticket.getFormTemplateId()).orElse(null);
        if (template == null) return TicketSlaPolicy.disabled();
        return slaPolicyParser.parse(template.getSchemaJson(), objectMapper);
    }

    private TicketSlaPolicy policyFor(Ticket ticket, Map<UUID, TicketSlaPolicy> cache) {
        return cache.computeIfAbsent(ticket.getFormTemplateId(), id -> {
            FormTemplate template = formTemplateRepository.findById(id).orElse(null);
            return template == null ? TicketSlaPolicy.disabled() : slaPolicyParser.parse(template.getSchemaJson(), objectMapper);
        });
    }

    private Ticket findTicket(UUID id) {
        return ticketRepository.findById(id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Ticket not found: " + id));
    }

    private boolean isAllowedTransition(TicketStatus current, TicketStatus next) {
        return switch (current) {
            case NEW -> next == TicketStatus.OPEN || next == TicketStatus.IN_PROGRESS || next == TicketStatus.CLOSED;
            case OPEN -> next == TicketStatus.IN_PROGRESS || next == TicketStatus.WAITING || next == TicketStatus.RESOLVED;
            case IN_PROGRESS -> next == TicketStatus.WAITING || next == TicketStatus.RESOLVED;
            case WAITING -> next == TicketStatus.OPEN || next == TicketStatus.IN_PROGRESS || next == TicketStatus.RESOLVED;
            case RESOLVED -> next == TicketStatus.CLOSED || next == TicketStatus.OPEN;
            case CLOSED -> next == TicketStatus.OPEN;
        };
    }

    private <T> void updateField(Ticket ticket, String field, T oldValue, T newValue,
                                 BiConsumer<Ticket, T> setter, java.util.function.Function<T, T> normalizer) {
        T normalized = normalizer.apply(newValue);
        if (Objects.equals(oldValue, normalized)) return;
        setter.accept(ticket, normalized);
        record(ticket.getId(), "FIELD_CHANGED", field, display(oldValue), display(normalized));
    }

    private void record(UUID ticketId, String action, String field, String oldValue, String newValue) {
        recordSystem(ticketId, currentActor(), action, field, oldValue, newValue);
    }

    private void recordSystem(UUID ticketId, String actor, String action, String field, String oldValue, String newValue) {
        historyRepository.save(TicketHistory.builder()
            .ticketId(ticketId)
            .actor(actor)
            .action(action)
            .fieldName(field)
            .oldValue(oldValue)
            .newValue(newValue)
            .build());
    }

    private String currentActor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && !"anonymousUser".equals(authentication.getPrincipal())) {
            return authentication.getName();
        }
        return "ANONYMOUS";
    }

    private static Authentication authenticatedUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || "anonymousUser".equals(authentication.getPrincipal())) {
            return null;
        }
        return authentication;
    }

    private static boolean isSupportStaff(Authentication authentication) {
        return authentication != null && authentication.getAuthorities().stream()
            .map(GrantedAuthority::getAuthority)
            .anyMatch(authority -> "ROLE_ADMIN".equals(authority) || "ROLE_ANALYST".equals(authority));
    }

    /** Staff-only actions stay open in no-auth mode; authenticated requesters are rejected. */
    private void requireSupportStaff() {
        Authentication authentication = authenticatedUser();
        if (authentication != null && !isSupportStaff(authentication)) {
            throw new AccessDeniedException("Support staff access required for this action.");
        }
    }

    /** Requesters may only read and comment on their own tickets; staff and no-auth mode keep full access. */
    private void requireTicketAccess(Ticket ticket) {
        Authentication authentication = authenticatedUser();
        if (authentication == null || isSupportStaff(authentication)) return;
        if (authentication.getPrincipal() instanceof AppUser user && isRequesterTicket(ticket, user)) return;
        throw new AccessDeniedException("You do not have access to this ticket.");
    }

    private void requireExistingAssignee(String assignedTo) {
        if (assignedTo == null) return;
        if (!userRepository.existsByUsername(assignedTo) && !userRepository.existsByEmail(assignedTo)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Assignee not found: " + assignedTo);
        }
    }

    private static boolean canUseInternalNotes() {
        Authentication authentication = authenticatedUser();
        return authentication == null || isSupportStaff(authentication);
    }

    private static boolean isRequesterVisibleAction(String action) {
        return "CREATED".equals(action) || "STATUS_CHANGED".equals(action) || "ASSIGNMENT_CHANGED".equals(action);
    }

    /** Requesters may only move their own resolved or closed ticket back to OPEN. */
    private static boolean isReopenRequest(Ticket ticket, TicketStatus nextStatus) {
        return nextStatus == TicketStatus.OPEN
            && (ticket.getStatus() == TicketStatus.RESOLVED || ticket.getStatus() == TicketStatus.CLOSED);
    }

    private static boolean isRequesterTicket(Ticket ticket, AppUser user) {
        String requesterEmail = normalized(ticket.getRequesterEmail());
        if (requesterEmail != null && (requesterEmail.equals(normalized(user.getEmail()))
                || requesterEmail.equals(normalized(user.getUsername())))) {
            return true;
        }
        String requesterName = normalized(ticket.getRequesterName());
        if (requesterName == null) return false;
        return matchesIdentity(requesterName, normalized(user.getFullName()))
            || matchesIdentity(requesterName, normalized(user.getUsername()));
    }

    private static boolean matchesIdentity(String requesterName, String candidate) {
        if (candidate == null) return false;
        if (requesterName.equals(candidate)) return true;
        if (requesterName.length() < 4 || candidate.length() < 4) return false;
        return requesterName.contains(candidate) || candidate.contains(requesterName);
    }

    private static String normalized(String value) {
        return value == null || value.isBlank() ? null : value.trim().toLowerCase(Locale.ROOT);
    }

    private String searchable(Ticket ticket) {
        return String.join(" ",
            safe(ticket.getTicketNumber()), safe(ticket.getTitle()), safe(ticket.getDescription()),
            safe(ticket.getRequesterName()), safe(ticket.getRequesterEmail()), safe(ticket.getCategory()))
            .toLowerCase(Locale.ROOT);
    }

    private String safe(String value) { return value == null ? "" : value; }
    private String trimToNull(String value) { return value == null || value.isBlank() ? null : value.trim(); }
    private String display(Object value) { return value == null ? null : value.toString(); }
    private LocalDateTime now() { return LocalDateTime.now(); }

    private String valueForField(Map<?, ?> data, Object fieldId) {
        if (fieldId == null || fieldId.toString().isBlank()) return null;
        return trimToNull(valueForField(data, fieldId.toString()));
    }

    private String valueForField(Map<?, ?> data, String fieldId) {
        Object value = data.get(fieldId);
        if (value == null) return null;
        if (value instanceof Collection<?> collection) return trimToNull(collection.stream().map(String::valueOf).collect(Collectors.joining(", ")));
        if (value instanceof Map<?, ?> map) {
            try { return trimToNull(objectMapper.writeValueAsString(map)); } catch (Exception ignored) { return null; }
        }
        return trimToNull(String.valueOf(value));
    }

    private TicketResponse toResponse(Ticket ticket) {
        return toResponse(ticket, policyFor(ticket), now());
    }

    private TicketResponse toResponse(Ticket ticket, TicketSlaPolicy policy, LocalDateTime now) {
        SlaState overall = slaCalculator.overallState(ticket, policy, now);
        SlaState first = slaCalculator.firstResponseState(ticket, policy, now);
        SlaState resolution = slaCalculator.resolutionState(ticket, policy, now);
        Long firstRemaining = ticket.getFirstResponseDueAt() == null || ticket.getFirstRespondedAt() != null ? null
            : slaCalculator.remainingMinutes(ticket.getFirstResponseDueAt(), now, ticket, policy);
        Long resolutionRemaining = ticket.getResolutionDueAt() == null || ticket.getStatus() == TicketStatus.RESOLVED || ticket.getStatus() == TicketStatus.CLOSED ? null
            : slaCalculator.remainingMinutes(ticket.getResolutionDueAt(), now, ticket, policy);
        return TicketResponse.builder()
            .id(ticket.getId())
            .ticketNumber(ticket.getTicketNumber())
            .formTemplateId(ticket.getFormTemplateId())
            .submissionId(ticket.getSubmissionId())
            .title(ticket.getTitle())
            .description(ticket.getDescription())
            .category(ticket.getCategory())
            .priority(ticket.getPriority())
            .status(ticket.getStatus())
            .requesterName(ticket.getRequesterName())
            .requesterEmail(ticket.getRequesterEmail())
            .assignedTo(ticket.getAssignedTo())
            .createdBy(ticket.getCreatedBy())
            .dueAt(ticket.getDueAt())
            .firstResponseDueAt(ticket.getFirstResponseDueAt())
            .firstRespondedAt(ticket.getFirstRespondedAt())
            .resolutionDueAt(ticket.getResolutionDueAt())
            .resolvedAt(ticket.getResolvedAt())
            .closedAt(ticket.getClosedAt())
            .slaConfigured(policy.isEnabled())
            .slaEnabled(policy.isEnabled() && ticket.getResolutionDueAt() != null)
            .slaStatus(overall)
            .firstResponseSlaStatus(first)
            .resolutionSlaStatus(resolution)
            .firstResponseRemainingMinutes(firstRemaining)
            .resolutionRemainingMinutes(resolutionRemaining)
            .slaPaused(slaCalculator.isPaused(ticket, policy))
            .slaPausedMinutes(ticket.getSlaPausedMinutes() == null ? 0 : ticket.getSlaPausedMinutes())
            .createdAt(ticket.getCreatedAt())
            .updatedAt(ticket.getUpdatedAt())
            .build();
    }

    private TicketCommentResponse toResponse(TicketComment comment) {
        return TicketCommentResponse.builder()
            .id(comment.getId()).ticketId(comment.getTicketId()).author(comment.getAuthor())
            .message(comment.getMessage()).internalNote(comment.isInternalNote()).createdAt(comment.getCreatedAt()).build();
    }

    private TicketHistoryResponse toResponse(TicketHistory history) {
        return TicketHistoryResponse.builder()
            .id(history.getId()).ticketId(history.getTicketId()).actor(history.getActor())
            .action(history.getAction()).fieldName(history.getFieldName()).oldValue(history.getOldValue())
            .newValue(history.getNewValue()).createdAt(history.getCreatedAt()).build();
    }
}
