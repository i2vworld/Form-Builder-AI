package com.generalform.service;

import com.generalform.dto.AttachmentFile;
import com.generalform.dto.EmailJobStartDto;
import com.generalform.dto.InsuranceEmailDetail;
import com.generalform.dto.InsuranceEmailResult;
import com.generalform.entity.EmailSendReport;
import com.generalform.repository.EmailSendReportRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;
import java.util.concurrent.Executor;

@Slf4j
@Service
public class InsuranceEmailService {

    private final JavaMailSender mailSender;
    private final TemplateEngine templateEngine;
    private final EmailSendReportRepository sendReportRepository;
    private final ObjectMapper objectMapper;
    private final Executor emailJobExecutor;

    @Value("${app.email.from:${spring.mail.username:noreply@i2vworld.com}}")
    private String fromEmail;

    @Value("${app.email.from-name:I2V Team}")
    private String fromName;

    @Value("${app.form-url:https://i2v-adhyhgbnargpfegb.southindia-01.azurewebsites.net/Response/e97e78ec-95f0-407c-96e8-b20d147ca8a8}")
    private String formUrl;

    public InsuranceEmailService(JavaMailSender mailSender, TemplateEngine templateEngine,
                                 EmailSendReportRepository sendReportRepository, ObjectMapper objectMapper,
                                 @Qualifier("emailJobExecutor") Executor emailJobExecutor) {
        this.mailSender = mailSender;
        this.templateEngine = templateEngine;
        this.sendReportRepository = sendReportRepository;
        this.objectMapper = objectMapper;
        this.emailJobExecutor = emailJobExecutor;
    }

    /**
     * Validates the uploads, registers the job for progress polling and starts
     * the batch in the background so the HTTP request can return immediately.
     */
    public EmailJobStartDto startInsuranceEmails(MultipartFile excelFile,
                                                 List<MultipartFile> employeeFiles,
                                                 String jobId) throws Exception {
        List<String[]> employees = readExcel(excelFile);
        Map<String, AttachmentFile> fileMap = buildFileMap(employeeFiles);

        String id = (jobId == null || jobId.isBlank()) ? UUID.randomUUID().toString() : jobId;
        EmailSendProgressTracker.Progress progress = EmailSendProgressTracker.start(id, employees.size());

        try {
            emailJobExecutor.execute(() -> {
                try {
                    if (progress != null) progress.markRunning();
                    InsuranceEmailResult result = sendAll(employees, fileMap, progress);
                    try {
                        persistSendReport(result);
                    } catch (Exception persistError) {
                        log.error("[SERVICE] job {}: could not save send report: {}", id, persistError.getMessage(), persistError);
                    }
                    if (progress != null) progress.finish(result);
                    log.info("[SERVICE] job {} finished — total={}, sent={}, failed={}, skipped={}, attached={}",
                            id, result.getTotalRows(), result.getEmailsSent(), result.getFailed(),
                            result.getSkippedNoEmail(), result.getFilesAttachedCount());
                } catch (Exception e) {
                    log.error("[SERVICE] job {} failed: {}", id, e.getMessage(), e);
                    if (progress != null) {
                        progress.fail(e.getMessage() == null ? "Email job failed" : e.getMessage());
                    }
                }
            });
        } catch (RuntimeException rejected) {
            log.error("[SERVICE] job {} rejected by executor: {}", id, rejected.getMessage());
            if (progress != null) progress.fail("Server is busy, please retry in a moment.");
            throw rejected;
        }

        log.info("[SERVICE] job {} started in background for {} employee(s)", id, employees.size());
        return EmailJobStartDto.builder().jobId(id).totalRows(employees.size()).build();
    }

    public List<EmailSendReport> getSendReports() {
        return sendReportRepository.findByReportTypeOrderByCreatedAtDesc("INSURANCE");
    }

    private InsuranceEmailResult sendAll(List<String[]> employees,
                                         Map<String, AttachmentFile> fileMap,
                                         EmailSendProgressTracker.Progress progress) {
        int totalRows = employees.size();
        int sent = 0;
        int failed = 0;
        int skippedNoEmail = 0;
        int filesAttached = 0;
        List<InsuranceEmailDetail> details = new ArrayList<>();

        for (String[] emp : employees) {
            String employeeId = emp[0];
            String employeeName = emp[1];
            String mobileNumber = emp[2];
            String email = emp[3];

            if (email == null || email.isBlank()) {
                skippedNoEmail++;
                if (progress != null) progress.recordSkipped();
                details.add(InsuranceEmailDetail.builder()
                        .employeeId(employeeId)
                        .employeeName(employeeName)
                        .mobileNumber(mobileNumber)
                        .email(email)
                        .status("SKIPPED")
                        .error("No email address found")
                        .fileAttached(false)
                        .build());
                continue;
            }

            try {
                AttachmentFile employeeFile = findFileForEmployee(employeeId, fileMap);
                boolean attached = employeeFile != null && employeeFile.content().length > 0;

                sendSingleEmail(employeeId, employeeName, mobileNumber, email, employeeFile);
                sent++;
                if (progress != null) progress.recordSent();
                if (attached) filesAttached++;

                details.add(InsuranceEmailDetail.builder()
                        .employeeId(employeeId)
                        .employeeName(employeeName)
                        .mobileNumber(mobileNumber)
                        .email(email)
                        .status("SENT")
                        .fileAttached(attached)
                        .build());

                log.info("[SERVICE] sent to {} for emp {} — fileAttached={}", email, employeeId, attached);
            } catch (Exception e) {
                failed++;
                if (progress != null) progress.recordFailed();
                log.error("[SERVICE] FAILED to {} for emp {}: {}", email, employeeId, e.getMessage(), e);
                details.add(InsuranceEmailDetail.builder()
                        .employeeId(employeeId)
                        .employeeName(employeeName)
                        .mobileNumber(mobileNumber)
                        .email(email)
                        .status("FAILED")
                        .error(e.getMessage())
                        .fileAttached(false)
                        .build());
            }
        }

        return InsuranceEmailResult.builder()
                .totalRows(totalRows)
                .emailsSent(sent)
                .failed(failed)
                .skippedNoEmail(skippedNoEmail)
                .filesAttachedCount(filesAttached)
                .details(details)
                .build();
    }

    private void persistSendReport(InsuranceEmailResult result) throws JsonProcessingException {
        sendReportRepository.save(EmailSendReport.builder()
                .reportType("INSURANCE")
                .totalRows(result.getTotalRows())
                .emailsSent(result.getEmailsSent())
                .failedCount(result.getFailed())
                .skippedNoEmail(result.getSkippedNoEmail())
                .filesAttachedCount(result.getFilesAttachedCount())
                .detailsJson(objectMapper.writeValueAsString(result.getDetails()))
                .build());
    }

    private AttachmentFile findFileForEmployee(String employeeId, Map<String, AttachmentFile> fileMap) {
        if (fileMap.isEmpty()) return null;

        String normalized = normalizeKey(employeeId);
        AttachmentFile file = fileMap.get(normalized);
        if (file != null) return file;

        String upper = employeeId.trim().toUpperCase();
        file = fileMap.get(upper);
        if (file != null) return file;

        String stripped = employeeId.replaceAll("\\s+", "").toUpperCase();
        file = fileMap.get(stripped);

        if (file == null) {
            log.warn("[SERVICE] No file for emp '{}' — tried keys [{}, {}, {}], available keys: {}",
                    employeeId, normalized, upper, stripped, fileMap.keySet());
        }
        return file;
    }

    private Map<String, AttachmentFile> buildFileMap(List<MultipartFile> employeeFiles) throws IOException {
        Map<String, AttachmentFile> map = new HashMap<>();

        if (employeeFiles == null || employeeFiles.isEmpty()) {
            log.warn("[SERVICE] No employee files provided (list is null or empty)");
            return map;
        }

        log.info("[SERVICE] Building file map from {} file(s)", employeeFiles.size());

        for (int i = 0; i < employeeFiles.size(); i++) {
            MultipartFile file = employeeFiles.get(i);
            String name = file.getOriginalFilename();
            if (name == null || name.isBlank()) {
                log.warn("[SERVICE] Skipping file at index {} — null/blank name", i);
                continue;
            }

            String id = name.contains(".") ? name.substring(0, name.lastIndexOf('.')) : name;
            String key = normalizeKey(id);
            String contentType = file.getContentType() == null ? "application/octet-stream" : file.getContentType();
            map.put(key, new AttachmentFile(name, contentType, file.getBytes()));

            log.info("[SERVICE] file[{}]: '{}' → key '{}' (size={} bytes)", i, name, key, file.getSize());
        }

        log.info("[SERVICE] File map built: {} entry(ies), keys={}", map.size(), map.keySet());
        return map;
    }

    private String normalizeKey(String value) {
        if (value == null) return "";
        return value.replaceAll("[^a-zA-Z0-9]", "").trim().toUpperCase();
    }

    private void sendSingleEmail(String employeeId, String employeeName, String mobileNumber,
                                   String email, AttachmentFile employeeFile) throws Exception {
        String html = renderEmailHtml(employeeId, employeeName, mobileNumber, email);

        MimeMessage message = mailSender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
        helper.setFrom(fromEmail, fromName);
        helper.setReplyTo(fromEmail, fromName);
        helper.setTo(email);
        helper.setSubject("Insurance Document - " + employeeId);
        helper.setText(html, true);

        // Embed I2V logo inline (cid:i2vLogo)
        try {
            ClassPathResource logoResource = new ClassPathResource("static/images/logo2.png");
            if (logoResource.exists()) {
                helper.addInline("i2vLogo", logoResource);
                log.info("[SERVICE] Embedded I2V logo inline for {}", email);
            } else {
                log.warn("[SERVICE] I2V logo not found at 'static/images/logo2.png' — email will show without logo for {}", email);
            }
        } catch (Exception ex) {
            log.warn("[SERVICE] Failed to embed I2V logo for {}: {}", email, ex.getMessage());
        }

        if (employeeFile != null && employeeFile.content().length > 0) {
            helper.addAttachment(employeeFile.filename(),
                    new ByteArrayResource(employeeFile.content()), employeeFile.contentType());
            log.info("[SERVICE] Attached '{}' to email for {}", employeeFile.filename(), email);
        } else {
            log.warn("[SERVICE] No file to attach for {} (emp {})", email, employeeId);
        }

        // Always attach the Family details form (if present on classpath)
        try {
            ClassPathResource familyDetails = new ClassPathResource("File/Family details for adding into Medical Insuarnce.xlsx");
            if (familyDetails.exists()) {
                // Use corrected filename for the recipient
                String familyDetailsFilename = "Family details for adding into Medical Insurance.xlsx";
                helper.addAttachment(familyDetailsFilename, familyDetails);
                log.info("[SERVICE] Attached family details form '{}' to email for {}", familyDetailsFilename, email);
            } else {
                log.warn("[SERVICE] Family details template not found on classpath at 'File/Family details for adding into Medical Insuarnce.xlsx' — skipping attachment for {}", email);
            }
        } catch (Exception ex) {
            log.warn("[SERVICE] Failed to attach family details form for {}: {}", email, ex.getMessage());
        }

        mailSender.send(message);
    }

    private String renderEmailHtml(String employeeId, String employeeName, String mobileNumber, String email) {
        Context ctx = new Context();
        ctx.setVariable("employeeId", employeeId);
        ctx.setVariable("employeeName", employeeName);
        ctx.setVariable("mobileNumber", mobileNumber);
        ctx.setVariable("email", email);
        ctx.setVariable("formUrl", formUrl);
        ctx.setVariable("sendDate", new Date());
        return templateEngine.process("email-insurance", ctx);
    }

    private List<String[]> readExcel(MultipartFile file) throws Exception {
        List<String[]> employees = new ArrayList<>();

        log.info("[SERVICE] Reading Excel: '{}' ({} bytes, {})",
                file.getOriginalFilename(), file.getSize(), file.getContentType());

        try (InputStream is = file.getInputStream();
             Workbook wb = WorkbookFactory.create(is)) {

            Sheet sheet = wb.getSheetAt(0);
            int lastRowNum = sheet.getLastRowNum();
            log.info("[SERVICE] Sheet: {} physical rows, lastRowNum={}", sheet.getPhysicalNumberOfRows(), lastRowNum);

            if (sheet.getPhysicalNumberOfRows() < 2) {
                log.warn("[SERVICE] Excel has < 2 rows — no data to process");
                return employees;
            }

            Row headerRow = sheet.getRow(0);
            if (headerRow != null) {
                DataFormatter fmt = new DataFormatter();
                StringBuilder hdr = new StringBuilder("[SERVICE] Headers: ");
                for (int c = 0; c < headerRow.getLastCellNum(); c++) {
                    hdr.append("[").append(c).append("]=").append(fmt.formatCellValue(headerRow.getCell(c))).append(" ");
                }
                log.info(hdr.toString());
            }

            DataFormatter formatter = new DataFormatter();
            for (int i = 1; i <= lastRowNum; i++) {
                Row row = sheet.getRow(i);
                if (row == null) continue;

                String employeeId = getCellVal(row, 0, formatter);
                String employeeName = getCellVal(row, 1, formatter);
                String mobileNumber = getCellVal(row, 2, formatter);
                String email = getCellVal(row, 3, formatter);

                log.info("[SERVICE] Row {}: id='{}', name='{}', mobile='{}', email='{}'",
                        i, employeeId, employeeName, mobileNumber, email);

                if (employeeId != null && !employeeId.isBlank()) {
                    employees.add(new String[]{employeeId, employeeName, mobileNumber, email});
                }
            }
        }

        log.info("[SERVICE] Total employees read: {}", employees.size());
        return employees;
    }

    private String getCellVal(Row row, int colIndex, DataFormatter formatter) {
        Cell cell = row.getCell(colIndex);
        if (cell == null) return "";
        return formatter.formatCellValue(cell).trim();
    }
}
