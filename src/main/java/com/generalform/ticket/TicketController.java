package com.generalform.ticket;

import com.generalform.ticket.dto.*;
import com.generalform.ticket.sla.SlaState;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/tickets")
@RequiredArgsConstructor
public class TicketController {

    private final TicketService service;

    @GetMapping
    public ResponseEntity<List<TicketResponse>> list(
            @RequestParam(required = false) UUID formTemplateId,
            @RequestParam(required = false) UUID submissionId,
            @RequestParam(required = false) TicketStatus status,
            @RequestParam(required = false) TicketPriority priority,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) SlaState slaStatus) {
        return ResponseEntity.ok(service.list(formTemplateId, submissionId, status, priority, search, slaStatus));
    }

    @PostMapping
    public ResponseEntity<TicketResponse> create(@Valid @RequestBody TicketCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(request));
    }

    @GetMapping("/{id}")
    public ResponseEntity<TicketResponse> get(@PathVariable UUID id) {
        return ResponseEntity.ok(service.get(id));
    }

    @PostMapping("/{id}/sla/apply")
    public ResponseEntity<TicketResponse> applySla(@PathVariable UUID id) {
        return ResponseEntity.ok(service.applySla(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<TicketResponse> update(@PathVariable UUID id, @Valid @RequestBody TicketUpdateRequest request) {
        return ResponseEntity.ok(service.update(id, request));
    }

    @PatchMapping("/{id}/status")
    public ResponseEntity<TicketResponse> changeStatus(@PathVariable UUID id, @Valid @RequestBody TicketStatusRequest request) {
        return ResponseEntity.ok(service.changeStatus(id, request.getStatus()));
    }

    @PatchMapping("/{id}/assignment")
    public ResponseEntity<TicketResponse> assign(@PathVariable UUID id, @RequestBody TicketAssignmentRequest request) {
        return ResponseEntity.ok(service.assign(id, request == null ? null : request.getAssignedTo()));
    }

    @PostMapping("/{id}/escalate")
    public ResponseEntity<TicketResponse> escalate(
            @PathVariable UUID id,
            @Valid @RequestBody TicketEscalationRequest request) {
        return ResponseEntity.ok(service.escalate(id, request));
    }

    @GetMapping("/{id}/comments")
    public ResponseEntity<List<TicketCommentResponse>> comments(@PathVariable UUID id) {
        return ResponseEntity.ok(service.comments(id));
    }

    @PostMapping("/{id}/comments")
    public ResponseEntity<TicketCommentResponse> addComment(
            @PathVariable UUID id,
            @Valid @RequestBody TicketCommentRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.addComment(id, request));
    }

    @GetMapping("/{id}/history")
    public ResponseEntity<List<TicketHistoryResponse>> history(@PathVariable UUID id) {
        return ResponseEntity.ok(service.history(id));
    }
}
