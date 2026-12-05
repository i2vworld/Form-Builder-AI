package com.generalform.controller;

import com.generalform.dto.InsuranceEmailResult;
import com.generalform.service.InsuranceEmailService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Collections;
import java.util.List;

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
            @RequestParam(value = "employeeFiles", required = false) List<MultipartFile> employeeFiles) {

        List<MultipartFile> files = employeeFiles != null ? employeeFiles : Collections.emptyList();
        log.info("[CONTROLLER] excelFile='{}' ({} bytes), employeeFiles count={}",
                excelFile.getOriginalFilename(), excelFile.getSize(), files.size());
        for (int i = 0; i < files.size(); i++) {
            MultipartFile f = files.get(i);
            log.info("[CONTROLLER]   file[{}]: name='{}', size={}, type={}",
                    i, f.getOriginalFilename(), f.getSize(), f.getContentType());
        }

        try {
            InsuranceEmailResult result = insuranceEmailService.sendInsuranceEmails(excelFile, files);
            log.info("[CONTROLLER] done — total={}, sent={}, failed={}, skipped={}, attached={}",
                    result.getTotalRows(), result.getEmailsSent(), result.getFailed(),
                    result.getSkippedNoEmail(), result.getFilesAttachedCount());
            return ResponseEntity.ok(result);
        } catch (Exception e) {
            log.error("[CONTROLLER] error: {}", e.getMessage(), e);
            return ResponseEntity.internalServerError().build();
        }
    }
}
