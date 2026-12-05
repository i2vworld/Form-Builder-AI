package com.generalform.controller;

import com.generalform.dto.EmailSendResult;
import com.generalform.dto.IncompleteSubmissionAnalysis;
import com.generalform.dto.SentEmailDetail;
import com.generalform.dto.IncompleteEmailSendReportDto;
import com.generalform.entity.IncompleteEmailSendReport;
import com.generalform.service.IncompleteSubmissionEmailService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/forms/{formId}")
@RequiredArgsConstructor
public class IncompleteSubmissionEmailController {

    private final IncompleteSubmissionEmailService emailService;

    @GetMapping("/incomplete-submissions")
    public ResponseEntity<List<IncompleteSubmissionAnalysis>> analyzeIncomplete(
            @PathVariable UUID formId,
            @RequestParam(required = false) String emailFieldId) {
        return ResponseEntity.ok(emailService.analyzeIncomplete(formId, emailFieldId));
    }

    @PostMapping("/send-incomplete-emails")
    public ResponseEntity<EmailSendResult> sendEmails(
            @PathVariable UUID formId,
            @RequestParam(required = false) String emailFieldId,
            @RequestParam(required = false) String frontendUrl,
            @RequestHeader(value = "Origin", required = false) String origin) {
        String effectiveFrontend = frontendUrl != null && !frontendUrl.isBlank() ? frontendUrl : origin;
        return ResponseEntity.ok(emailService.sendEmails(formId, emailFieldId, effectiveFrontend));
    }

    @PostMapping("/submit-missing-fields")
    public ResponseEntity<Map<String, String>> submitMissingFields(
            @PathVariable UUID formId,
            @RequestParam Map<String, String> formData) {
        emailService.processMissingFieldsSubmission(formId, formData);
        return ResponseEntity.ok(Map.of(
            "status", "success",
            "message", "Your missing fields have been submitted successfully."
        ));
    }

    @PostMapping("/send-incomplete-email/{submissionId}")
    public ResponseEntity<SentEmailDetail> sendSingleEmail(
            @PathVariable UUID formId,
            @PathVariable UUID submissionId,
            @RequestParam(required = false) String emailFieldId,
            @RequestParam(required = false) String frontendUrl,
            @RequestHeader(value = "Origin", required = false) String origin) {
        String effectiveFrontend = frontendUrl != null && !frontendUrl.isBlank() ? frontendUrl : origin;
        return ResponseEntity.ok(emailService.sendSingleToSubscriber(formId, submissionId, emailFieldId, effectiveFrontend));
    }

    @GetMapping("/preview-email/{submissionId}")
    public ResponseEntity<String> previewEmail(
            @PathVariable UUID formId,
            @PathVariable UUID submissionId,
            @RequestParam(required = false) String emailFieldId,
            @RequestParam(required = false) String frontendUrl,
            @RequestHeader(value = "Origin", required = false) String origin) {
        String effectiveFrontend = frontendUrl != null && !frontendUrl.isBlank() ? frontendUrl : origin;
        String html = emailService.previewEmailHtml(formId, submissionId, emailFieldId, effectiveFrontend);
        return ResponseEntity.ok()
            .contentType(org.springframework.http.MediaType.TEXT_HTML)
            .body(html);
    }

    @GetMapping("/incomplete-email-reports")
    public ResponseEntity<List<IncompleteEmailSendReportDto>> getSendReports(@PathVariable UUID formId) {
        List<IncompleteEmailSendReport> reports = emailService.getSendReports(formId);
        List<IncompleteEmailSendReportDto> dtos = reports.stream().map(r -> IncompleteEmailSendReportDto.builder()
                .id(r.getId())
                .formId(r.getFormId())
                .mode(r.getMode())
                .totalSubmissions(r.getTotalSubmissions())
                .incompleteCount(r.getIncompleteCount())
                .emailsSent(r.getEmailsSent())
                .skippedNoEmail(r.getSkippedNoEmail())
                .failedCount(r.getFailedCount())
                .triggeredBy(r.getTriggeredBy())
                .detailsJson(r.getDetailsJson())
                .createdAt(r.getCreatedAt())
                .build()).toList();
        return ResponseEntity.ok(dtos);
    }
}
