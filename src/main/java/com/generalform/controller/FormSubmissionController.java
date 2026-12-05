package com.generalform.controller;

import com.generalform.dto.FormSubmissionRequest;
import com.generalform.dto.FormSubmissionResponse;
import com.generalform.dto.ImportResult;
import com.generalform.repository.FormTemplateRepository;
import com.generalform.service.FormSubmissionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/forms/{formId}/submit")
@RequiredArgsConstructor
public class FormSubmissionController {

    private final FormSubmissionService service;
    private final FormTemplateRepository templateRepository;

    @GetMapping("/export")
    public ResponseEntity<byte[]> export(@PathVariable UUID formId, @RequestParam(defaultValue = "csv") String format) {
        String templateName = templateRepository.findById(formId)
            .map(t -> t.getName().replaceAll("[^a-zA-Z0-9_\\-]", "_"))
            .orElse("export");

        byte[] bytes = service.exportCsv(formId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_OCTET_STREAM);
        headers.setContentDispositionFormData("attachment", templateName + "_submissions.csv");
        return ResponseEntity.ok().headers(headers).body(bytes);
    }

    @GetMapping("/check-unique")
    public ResponseEntity<Map<String, Object>> checkUnique(
            @PathVariable UUID formId,
            @RequestParam String fieldId,
            @RequestParam String value,
            @RequestParam(required = false) UUID excludeSubmissionId) {
        boolean unique = service.isFieldValueUnique(formId, fieldId, value, excludeSubmissionId);
        return ResponseEntity.ok(Map.of("unique", unique));
    }

    @PostMapping("/import")
    public ResponseEntity<Map<String, Object>> importSubmissions(
            @PathVariable UUID formId,
            @RequestParam("file") MultipartFile file) throws Exception {
        String filename = file.getOriginalFilename();
        ImportResult result;
        if (filename != null && (filename.endsWith(".xlsx") || filename.endsWith(".xls"))) {
            result = service.importFromExcel(formId, file);
        } else {
            result = service.importFromCsv(formId, file);
        }
        if (result.skipped() > 0) {
            return ResponseEntity.ok(Map.of(
                "message", "Import partial: " + result.imported() + " imported, "
                    + result.skipped() + " skipped (duplicate unique values)"
            ));
        }
        return ResponseEntity.ok(Map.of("imported", result.imported(), "skipped", 0));
    }

    @PostMapping
    public ResponseEntity<FormSubmissionResponse> submit(
            @PathVariable UUID formId,
            @Valid @RequestBody FormSubmissionRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.submit(formId, request));
    }

    @GetMapping
    public ResponseEntity<List<FormSubmissionResponse>> getByFormId(@PathVariable UUID formId) {
        return ResponseEntity.ok(service.getByFormId(formId));
    }

    @GetMapping("/{submissionId}")
    public ResponseEntity<FormSubmissionResponse> getById(@PathVariable UUID submissionId) {
        return ResponseEntity.ok(service.getById(submissionId));
    }

    @PutMapping("/{submissionId}")
    public ResponseEntity<FormSubmissionResponse> update(
            @PathVariable UUID formId,
            @PathVariable UUID submissionId,
            @Valid @RequestBody FormSubmissionRequest request) {
        return ResponseEntity.ok(service.updateSubmission(formId, submissionId, request));
    }

    @DeleteMapping("/{submissionId}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID formId,
            @PathVariable UUID submissionId) {
        service.deleteSubmission(formId, submissionId);
        return ResponseEntity.noContent().build();
    }
}
