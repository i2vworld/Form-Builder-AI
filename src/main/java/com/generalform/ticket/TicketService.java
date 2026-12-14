package com.generalform.ticket;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.generalform.entity.FormSubmission;
import com.generalform.entity.FormTemplate;
import com.generalform.repository.FormSubmissionRepository;
import com.generalform.repository.FormTemplateRepository;
import com.generalform.ticket.dto.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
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
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Transactional(readOnly = true)
    public List<TicketResponse> list(UUID formTemplateId, UUID submissionId, TicketStatus status,
                                     TicketPriority priority, String search) {
        List<Ticket> tickets;
        if (submissionId != null) {
            tickets = ticketRepository.findBySubmissionIdOrderByCreatedAtDesc(submissionId);
        } else if (formTemplateId != null) {
            tickets = ticketRepository.findByFormTemplateIdOrderByCreatedAtDesc(formTemplateId);
        } else {
            tickets = ticketRepository.findAllByOrderByCreatedAtDesc();
        }
        String normalizedSearch = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        return tickets.stream()
            .filter(ticket -> status == null || ticket.getStatus() == status)
            .filter(ticket -> priority == null || ticket.getPriority() == priority)
            .filter(ticket -> normalizedSearch.isBlank() || searchable(ticket).contains(normalizedSearch))
            .map(this::toResponse)
            .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public TicketResponse get(UUID id) {
        return toResponse(findTicket(id));
    }

    public TicketResponse create(TicketCreateRequest request) {
        if (!formTemplateRepository.existsById(request.getFormTemplateId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Form template not found: " + request.getFormTemplateId());
        }
        if (request.getSubmissionId() != null && submissionRepository
                .findByIdAndFormTemplateId(request.getSubmissionId(), request.getFormTemplateId()).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Submission not found for the selected form");
        }

        String ticketNumber = "TKT-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase(Locale.ROOT);
        Ticket ticket = Ticket.builder()
            .ticketNumber(ticketNumber)
            .formTemplateId(request.getFormTemplateId())
            .submissionId(request.getSubmissionId())
            .title(request.getTitle().trim())
            .description(trimToNull(request.getDescription()))
            .category(trimToNull(request.getCategory()))
            .priority(request.getPriority() == null ? TicketPriority.MEDIUM : request.getPriority())
            .requesterName(trimToNull(request.getRequesterName()))
            .requesterEmail(trimToNull(request.getRequesterEmail()))
            .dueAt(request.getDueAt())
            .createdBy(currentActor())
            .build();
        ticket = ticketRepository.saveAndFlush(ticket);
        record(ticket.getId(), "CREATED", null, null, ticket.getTitle());
        return toResponse(ticket);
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
        Ticket ticket = findTicket(id);
        updateField(ticket, "title", ticket.getTitle(), request.getTitle(), Ticket::setTitle, value -> value == null ? null : value.trim());
        updateField(ticket, "description", ticket.getDescription(), trimToNull(request.getDescription()), Ticket::setDescription, value -> value);
        updateField(ticket, "category", ticket.getCategory(), trimToNull(request.getCategory()), Ticket::setCategory, value -> value);
        updateField(ticket, "priority", ticket.getPriority(), request.getPriority(), Ticket::setPriority, value -> value);
        updateField(ticket, "requesterName", ticket.getRequesterName(), trimToNull(request.getRequesterName()), Ticket::setRequesterName, value -> value);
        updateField(ticket, "requesterEmail", ticket.getRequesterEmail(), trimToNull(request.getRequesterEmail()), Ticket::setRequesterEmail, value -> value);
        updateField(ticket, "dueAt", ticket.getDueAt(), request.getDueAt(), Ticket::setDueAt, value -> value);
        return toResponse(ticketRepository.save(ticket));
    }

    public TicketResponse changeStatus(UUID id, TicketStatus nextStatus) {
        Ticket ticket = findTicket(id);
        TicketStatus current = ticket.getStatus();
        if (current == nextStatus) return toResponse(ticket);
        if (!isAllowedTransition(current, nextStatus)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Cannot change ticket status from " + current + " to " + nextStatus);
        }
        ticket.setStatus(nextStatus);
        LocalDateTime now = LocalDateTime.now();
        if (nextStatus == TicketStatus.RESOLVED) ticket.setResolvedAt(now);
        if (nextStatus == TicketStatus.CLOSED) ticket.setClosedAt(now);
        if (nextStatus == TicketStatus.OPEN || nextStatus == TicketStatus.IN_PROGRESS || nextStatus == TicketStatus.WAITING) {
            ticket.setClosedAt(null);
            if (nextStatus != TicketStatus.RESOLVED) ticket.setResolvedAt(null);
        }
        ticket = ticketRepository.save(ticket);
        record(ticket.getId(), "STATUS_CHANGED", "status", current.name(), nextStatus.name());
        return toResponse(ticket);
    }

    public TicketResponse assign(UUID id, String assignedTo) {
        Ticket ticket = findTicket(id);
        String next = trimToNull(assignedTo);
        String old = ticket.getAssignedTo();
        if (Objects.equals(old, next)) return toResponse(ticket);
        ticket.setAssignedTo(next);
        ticket = ticketRepository.save(ticket);
        record(ticket.getId(), "ASSIGNMENT_CHANGED", "assignedTo", old, next);
        return toResponse(ticket);
    }

    @Transactional(readOnly = true)
    public List<TicketCommentResponse> comments(UUID id) {
        ensureExists(id);
        return commentRepository.findByTicketIdOrderByCreatedAtAsc(id).stream().map(this::toResponse).toList();
    }

    public TicketCommentResponse addComment(UUID id, TicketCommentRequest request) {
        ensureExists(id);
        TicketComment comment = TicketComment.builder()
            .ticketId(id)
            .author(currentActor())
            .message(request.getMessage().trim())
            .internalNote(request.isInternalNote())
            .build();
        comment = commentRepository.save(comment);
        record(id, "COMMENT_ADDED", "internalNote", null, Boolean.toString(comment.isInternalNote()));
        return toResponse(comment);
    }

    @Transactional(readOnly = true)
    public List<TicketHistoryResponse> history(UUID id) {
        ensureExists(id);
        return historyRepository.findByTicketIdOrderByCreatedAtAsc(id).stream().map(this::toResponse).toList();
    }

    public void deleteForForm(UUID formTemplateId) {
        ticketRepository.deleteByFormTemplateId(formTemplateId);
    }

    public void deleteForSubmission(UUID submissionId) {
        ticketRepository.deleteBySubmissionId(submissionId);
    }

    private Ticket findTicket(UUID id) {
        return ticketRepository.findById(id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Ticket not found: " + id));
    }

    private void ensureExists(UUID id) {
        if (!ticketRepository.existsById(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Ticket not found: " + id);
        }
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
        historyRepository.save(TicketHistory.builder()
            .ticketId(ticketId)
            .actor(currentActor())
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

    private String searchable(Ticket ticket) {
        return String.join(" ",
            safe(ticket.getTicketNumber()), safe(ticket.getTitle()), safe(ticket.getDescription()),
            safe(ticket.getRequesterName()), safe(ticket.getRequesterEmail()), safe(ticket.getCategory()))
            .toLowerCase(Locale.ROOT);
    }

    private String safe(String value) { return value == null ? "" : value; }
    private String trimToNull(String value) { return value == null || value.isBlank() ? null : value.trim(); }
    private String display(Object value) { return value == null ? null : value.toString(); }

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
            .resolvedAt(ticket.getResolvedAt())
            .closedAt(ticket.getClosedAt())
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
