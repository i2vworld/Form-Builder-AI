package com.generalform.controller;

import com.generalform.dto.InsuranceEmailResult;
import com.generalform.dto.EmailSendReportDto;
import com.generalform.entity.EmailSendReport;
import com.generalform.service.InsuranceEmailService;
import com.generalform.service.EmailSendProgressTracker;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Collections;
import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/insurance")
public class InsuranceEmailController {

    private final InsuranceEmailService insuranceEmailService;

    public InsuranceEmailController(InsuranceEmailService insuranceEmailService) {
        this.insuranceEmailService = insuranceEmailService;
    }

    @PostMapping("/send-emails")
    public ResponseEntity<InsuranceEmailResult> sendEmails(
            @RequestParam("excelFile") MultipartFile excelFile,
            @RequestParam(value = "employeeFiles", required = false) List<MultipartFile> employeeFiles,
            @RequestParam(value = "jobId", required = false) String jobId) {

        List<MultipartFile> files = employeeFiles != null ? employeeFiles : Collections.emptyList();
        log.info("[CONTROLLER] excelFile='{}' ({} bytes), employeeFiles count={}",
                excelFile.getOriginalFilename(), excelFile.getSize(), files.size());
        for (int i = 0; i < files.size(); i++) {
            MultipartFile f = files.get(i);
            log.info("[CONTROLLER]   file[{}]: name='{}', size={}, type={}",
                    i, f.getOriginalFilename(), f.getSize(), f.getContentType());
        }

        try {
            InsuranceEmailResult result = insuranceEmailService.sendInsuranceEmails(excelFile, files, jobId);
            log.info("[CONTROLLER] done — total={}, sent={}, failed={}, skipped={}, attached={}",
                    result.getTotalRows(), result.getEmailsSent(), result.getFailed(),
                    result.getSkippedNoEmail(), result.getFilesAttachedCount());
            return ResponseEntity.ok(result);
        } catch (Exception e) {
            log.error("[CONTROLLER] error: {}", e.getMessage(), e);
            return ResponseEntity.internalServerError().build();
        }
    }

    @GetMapping("/send-progress/{jobId}")
    public ResponseEntity<Map<String, Object>> getSendProgress(@PathVariable String jobId) {
        Map<String, Object> snapshot = EmailSendProgressTracker.snapshot(jobId);
        return snapshot == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(snapshot);
    }

    @GetMapping("/send-reports")
    public ResponseEntity<List<EmailSendReportDto>> getSendReports() {
        List<EmailSendReportDto> reports = insuranceEmailService.getSendReports().stream()
                .map(this::toDto)
                .toList();
        return ResponseEntity.ok(reports);
    }

    private EmailSendReportDto toDto(EmailSendReport report) {
        return EmailSendReportDto.builder()
                .id(report.getId())
                .reportType(report.getReportType())
                .totalRows(report.getTotalRows())
                .emailsSent(report.getEmailsSent())
                .failedCount(report.getFailedCount())
                .skippedNoEmail(report.getSkippedNoEmail())
                .filesAttachedCount(report.getFilesAttachedCount())
                .detailsJson(report.getDetailsJson())
                .createdAt(report.getCreatedAt())
                .build();
    }
}
