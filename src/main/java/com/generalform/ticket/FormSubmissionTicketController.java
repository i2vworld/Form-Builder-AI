package com.generalform.ticket;

import com.generalform.ticket.dto.TicketCreateRequest;
import com.generalform.ticket.dto.TicketResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/forms/{formId}/submissions/{submissionId}/tickets")
@RequiredArgsConstructor
public class FormSubmissionTicketController {

    private final TicketService service;

    @GetMapping
    public ResponseEntity<List<TicketResponse>> list(
            @PathVariable UUID formId,
            @PathVariable UUID submissionId) {
        return ResponseEntity.ok(service.list(formId, submissionId, null, null, null, null));
    }

    @PostMapping
    public ResponseEntity<TicketResponse> create(
            @PathVariable UUID formId,
            @PathVariable UUID submissionId,
            @Valid @RequestBody TicketCreateRequest request) {
        request.setFormTemplateId(formId);
        request.setSubmissionId(submissionId);
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(request));
    }
}

