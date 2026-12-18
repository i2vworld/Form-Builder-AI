package com.generalform.controller;

import com.generalform.dto.EsiEmailResult;
import com.generalform.dto.EmailSendReportDto;
import com.generalform.entity.EmailSendReport;
import com.generalform.service.EsiEmailService;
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
@RequestMapping("/api/esi")
public class EsiEmailController {

    private final EsiEmailService esiEmailService;

    public EsiEmailController(EsiEmailService esiEmailService) {
        this.esiEmailService = esiEmailService;
    }

    @PostMapping("/send-emails")
    public ResponseEntity<EsiEmailResult> sendEmails(
            @RequestParam("excelFile") MultipartFile excelFile,
            @RequestParam(value = "employeeFiles", required = false) List<MultipartFile> employeeFiles,
            @RequestParam(value = "jobId", required = false) String jobId) {

        List<MultipartFile> files = employeeFiles != null ? employeeFiles : Collections.emptyList();
        log.info("[ESI-CONTROLLER] excelFile='{}' ({} bytes), employeeFiles count={}",
                excelFile.getOriginalFilename(), excelFile.getSize(), files.size());
        for (int i = 0; i < files.size(); i++) {
            MultipartFile f = files.get(i);
            log.info("[ESI-CONTROLLER]   file[{}]: name='{}', size={}, type={}",
                    i, f.getOriginalFilename(), f.getSize(), f.getContentType());
        }

        try {
            EsiEmailResult result = esiEmailService.sendEsiEmails(excelFile, files, jobId);
            log.info("[ESI-CONTROLLER] done — total={}, sent={}, failed={}, skipped={}, attached={}",
                    result.getTotalRows(), result.getEmailsSent(), result.getFailed(),
                    result.getSkippedNoEmail(), result.getFilesAttachedCount());
            return ResponseEntity.ok(result);
        } catch (Exception e) {
            log.error("[ESI-CONTROLLER] error: {}", e.getMessage(), e);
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
        List<EmailSendReportDto> reports = esiEmailService.getSendReports().stream()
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
