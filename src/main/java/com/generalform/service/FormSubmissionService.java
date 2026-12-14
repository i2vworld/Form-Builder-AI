package com.generalform.service;

import com.generalform.dto.FileAttachmentResponse;
import com.generalform.dto.FormSubmissionRequest;
import com.generalform.dto.FormSubmissionResponse;
import com.generalform.dto.ImportResult;
import com.generalform.dto.SubmissionEmailPayload;
import com.generalform.entity.FileAttachment;
import com.generalform.entity.FormSubmission;
import com.generalform.entity.FormTemplate;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.generalform.repository.FileAttachmentRepository;
import com.generalform.repository.FormExportConfigRepository;
import com.generalform.repository.FormSubmissionRepository;
import com.generalform.repository.FormTemplateRepository;
import com.generalform.ticket.TicketService;
import lombok.RequiredArgsConstructor;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.poi.ss.usermodel.*;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional
public class FormSubmissionService {

    private final FormSubmissionRepository submissionRepository;
    private final FormTemplateRepository templateRepository;
    private final FileAttachmentRepository fileAttachmentRepository;
    private final FormExportConfigRepository exportConfigRepository;
    private final SubmissionEmailService submissionEmailService;
    private final TicketService ticketService;

    public FormSubmissionResponse submit(UUID formTemplateId, FormSubmissionRequest request) {
        FormTemplate template = templateRepository.findById(formTemplateId)
            .orElseThrow(() -> new RuntimeException("Form template not found: " + formTemplateId));
        if (!template.isActive()) {
            throw new RuntimeException("This form is currently disabled and not accepting submissions");
        }

        validateUniqueness(formTemplateId, request.getSubmissionData(), null);

        FormSubmission submission = FormSubmission.builder()
            .formTemplateId(formTemplateId)
            .submissionData(request.getSubmissionData())
            .submittedBy(request.getSubmittedBy())
            .build();
        submission = submissionRepository.save(submission);
        ticketService.createAutomaticIfConfigured(template, submission);
        dispatchSubmissionEmail(template, submission, false);

        return toResponse(submission);
    }

    public boolean isFieldValueUnique(UUID formTemplateId, String fieldId, String value, UUID excludeSubmissionId) {
        if (value == null || value.isBlank()) return true;
        List<FormSubmission> submissions = submissionRepository.findByFormTemplateIdOrderBySubmittedAtDesc(formTemplateId);
        ObjectMapper mapper = new ObjectMapper();
        for (FormSubmission sub : submissions) {
            if (excludeSubmissionId != null && sub.getId().equals(excludeSubmissionId)) continue;
            try {
                Map<String, Object> data = mapper.readValue(sub.getSubmissionData(),
                    new TypeReference<Map<String, Object>>() {});
                Object existing = data.get(fieldId);
                if (existing != null && value.equals(existing.toString())) {
                    return false;
                }
            } catch (Exception ignored) {}
        }
        return true;
    }

    private void validateUniqueness(UUID formTemplateId, String submissionDataJson, UUID excludeSubmissionId) {
        FormTemplate template = templateRepository.findById(formTemplateId).orElse(null);
        if (template == null) return;

        Map<String, String> uniqueFields = extractUniqueFields(template.getSchemaJson());
        if (uniqueFields.isEmpty()) return;

        ObjectMapper mapper = new ObjectMapper();
        try {
            Map<String, Object> data = mapper.readValue(submissionDataJson,
                new TypeReference<Map<String, Object>>() {});
            for (Map.Entry<String, String> entry : uniqueFields.entrySet()) {
                String fieldId = entry.getKey();
                String label = entry.getValue();
                Object val = data.get(fieldId);
                if (val != null && !val.toString().isBlank()) {
                    if (!isFieldValueUnique(formTemplateId, fieldId, val.toString(), excludeSubmissionId)) {
                        throw new ResponseStatusException(HttpStatus.CONFLICT,
                            "Duplicate value for '" + label + "': '" + val + "' already exists");
                    }
                }
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception ignored) {}
    }

    @Transactional(readOnly = true)
    public List<FormSubmissionResponse> getByFormId(UUID formTemplateId) {
        return submissionRepository.findByFormTemplateIdOrderBySubmittedAtDesc(formTemplateId).stream()
            .map(this::toResponse)
            .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public FormSubmissionResponse getById(UUID id) {
        FormSubmission submission = submissionRepository.findById(id)
            .orElseThrow(() -> new RuntimeException("Submission not found: " + id));
        return toResponse(submission);
    }

    public FormSubmissionResponse updateSubmission(UUID formTemplateId, UUID submissionId, FormSubmissionRequest request) {
        FormSubmission submission = submissionRepository.findByIdAndFormTemplateId(submissionId, formTemplateId)
            .orElseThrow(() -> new RuntimeException("Submission not found: " + submissionId + " for form: " + formTemplateId));

        validateUniqueness(formTemplateId, request.getSubmissionData(), submissionId);

        submission.setSubmissionData(request.getSubmissionData());
        submission.setSubmittedBy(request.getSubmittedBy());
        submission.setSubmittedAt(LocalDateTime.now());
        submission = submissionRepository.save(submission);

        FormTemplate template = templateRepository.findById(formTemplateId).orElse(null);
        if (template != null) {
            ticketService.createAutomaticIfConfigured(template, submission);
            dispatchSubmissionEmail(template, submission, true);
        }

        return toResponse(submission);
    }

    private void dispatchSubmissionEmail(FormTemplate template, FormSubmission submission, boolean update) {
        SubmissionEmailPayload payload = new SubmissionEmailPayload(
            template.getId(),
            submission.getId(),
            template.getName(),
            template.getSchemaJson(),
            submission.getSubmissionData(),
            submission.getSubmittedBy(),
            submission.getSubmittedAt(),
            update);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            submissionEmailService.send(payload);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                submissionEmailService.send(payload);
            }
        });
    }

    public void deleteSubmission(UUID formTemplateId, UUID submissionId) {
        FormSubmission submission = submissionRepository.findByIdAndFormTemplateId(submissionId, formTemplateId)
            .orElseThrow(() -> new RuntimeException("Submission not found: " + submissionId + " for form: " + formTemplateId));
        fileAttachmentRepository.deleteBySubmissionId(submissionId);
        ticketService.deleteForSubmission(submissionId);
        submissionRepository.delete(submission);
    }

    public ImportResult importFromCsv(UUID formTemplateId, MultipartFile file) throws Exception {
        FormTemplate template = templateRepository.findById(formTemplateId)
            .orElseThrow(() -> new RuntimeException("Form template not found: " + formTemplateId));
        Map<String, String> labelToId = extractLabelToIdMap(template.getSchemaJson());
        Map<String, String> uniqueFields = extractUniqueFields(template.getSchemaJson());
        Set<String> existingUniqueValues = loadExistingUniqueValues(formTemplateId, uniqueFields);
        Set<String> seenInBatch = new HashSet<>();

        String content = new String(file.getBytes(), StandardCharsets.UTF_8);
        CSVParser parser = CSVParser.parse(content, CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).build());
        List<String> headers = parser.getHeaderNames();
        int count = 0;
        int skipped = 0;
        ObjectMapper mapper = new ObjectMapper();

        List<FormSubmission> buffer = new ArrayList<>();

        for (var record : parser) {
            Map<String, Object> data = new LinkedHashMap<>();
            String submittedBy = null;
            for (String header : headers) {
                String val = record.get(header);
                if ("submitted_by".equals(header) || "Submitted By".equals(header)) {
                    submittedBy = val;
                } else if ("submitted_at".equals(header) || "Submitted At".equals(header)) {
                    // skip metadata column
                } else {
                    String fieldId = labelToId.getOrDefault(header, header);
                    data.put(fieldId, val);
                }
            }

            if (!isUniqueInBatch(uniqueFields, data, seenInBatch)
                || isDuplicateWithExisting(uniqueFields, data, existingUniqueValues)) {
                skipped++;
                continue;
            }

            addToBatchSet(uniqueFields, data, seenInBatch);
            addToExistingSet(uniqueFields, data, existingUniqueValues);
            FormSubmission submission = FormSubmission.builder()
                .formTemplateId(formTemplateId)
                .submissionData(mapper.writeValueAsString(data))
                .submittedBy(submittedBy)
                .build();
            buffer.add(submission);
            count++;
        }
        submissionRepository.saveAll(buffer);
        submissionRepository.flush();
        if (skipped > 0) {
            return new ImportResult(count, skipped);
        }
        return new ImportResult(count, 0);
    }

    public ImportResult importFromExcel(UUID formTemplateId, MultipartFile file) throws Exception {
        FormTemplate template = templateRepository.findById(formTemplateId)
            .orElseThrow(() -> new RuntimeException("Form template not found: " + formTemplateId));
        Map<String, String> labelToId = extractLabelToIdMap(template.getSchemaJson());
        Map<String, String> uniqueFields = extractUniqueFields(template.getSchemaJson());
        Set<String> existingUniqueValues = loadExistingUniqueValues(formTemplateId, uniqueFields);
        Set<String> seenInBatch = new HashSet<>();

        Workbook wb = WorkbookFactory.create(file.getInputStream());
        Sheet sheet = wb.getSheetAt(0);
        if (sheet.getPhysicalNumberOfRows() < 2) return new ImportResult(0, 0);

        Row headerRow = sheet.getRow(0);
        List<String> headers = new ArrayList<>();
        for (Cell cell : headerRow) {
            headers.add(getCellValue(cell));
        }

        int count = 0;
        int skipped = 0;
        ObjectMapper mapper = new ObjectMapper();
        DataFormatter formatter = new DataFormatter();
        List<FormSubmission> buffer = new ArrayList<>();

        for (int i = 1; i <= sheet.getLastRowNum(); i++) {
            Row row = sheet.getRow(i);
            if (row == null) continue;
            Map<String, Object> data = new LinkedHashMap<>();
            String submittedBy = null;
            for (int j = 0; j < headers.size(); j++) {
                String val = j < row.getLastCellNum() ? formatter.formatCellValue(row.getCell(j)) : "";
                String header = headers.get(j);
                if ("submitted_by".equals(header) || "Submitted By".equals(header)) {
                    submittedBy = val;
                } else if (!"submitted_at".equals(header) && !"Submitted At".equals(header)) {
                    String fieldId = labelToId.getOrDefault(header, header);
                    data.put(fieldId, val);
                }
            }

            if (!isUniqueInBatch(uniqueFields, data, seenInBatch)
                || isDuplicateWithExisting(uniqueFields, data, existingUniqueValues)) {
                skipped++;
                continue;
            }

            addToBatchSet(uniqueFields, data, seenInBatch);
            addToExistingSet(uniqueFields, data, existingUniqueValues);
            FormSubmission submission = FormSubmission.builder()
                .formTemplateId(formTemplateId)
                .submissionData(mapper.writeValueAsString(data))
                .submittedBy(submittedBy)
                .build();
            buffer.add(submission);
            count++;
        }
        wb.close();
        submissionRepository.saveAll(buffer);
        submissionRepository.flush();
        if (skipped > 0) {
            return new ImportResult(count, skipped);
        }
        return new ImportResult(count, 0);
    }

    private Set<String> loadExistingUniqueValues(UUID formTemplateId, Map<String, String> uniqueFields) {
        Set<String> values = new HashSet<>();
        if (uniqueFields.isEmpty()) return values;
        List<FormSubmission> subs = submissionRepository.findByFormTemplateIdOrderBySubmittedAtDesc(formTemplateId);
        ObjectMapper mapper = new ObjectMapper();
        for (FormSubmission sub : subs) {
            try {
                Map<String, Object> data = mapper.readValue(sub.getSubmissionData(),
                    new TypeReference<Map<String, Object>>() {});
                for (String fieldId : uniqueFields.keySet()) {
                    Object val = data.get(fieldId);
                    if (val != null && !val.toString().isBlank()) {
                        values.add(fieldId + "::" + val.toString());
                    }
                }
            } catch (Exception ignored) {}
        }
        return values;
    }

    private boolean isDuplicateWithExisting(Map<String, String> uniqueFields, Map<String, Object> data, Set<String> existing) {
        if (uniqueFields.isEmpty()) return false;
        for (String fieldId : uniqueFields.keySet()) {
            Object val = data.get(fieldId);
            if (val != null && !val.toString().isBlank()) {
                if (existing.contains(fieldId + "::" + val.toString())) return true;
            }
        }
        return false;
    }

    private void addToExistingSet(Map<String, String> uniqueFields, Map<String, Object> data, Set<String> existing) {
        for (String fieldId : uniqueFields.keySet()) {
            Object val = data.get(fieldId);
            if (val != null && !val.toString().isBlank()) {
                existing.add(fieldId + "::" + val.toString());
            }
        }
    }

    private boolean isUniqueInBatch(Map<String, String> uniqueFields, Map<String, Object> data, Set<String> seen) {
        if (uniqueFields.isEmpty()) return true;
        for (String fieldId : uniqueFields.keySet()) {
            Object val = data.get(fieldId);
            if (val != null && !val.toString().isBlank()) {
                String key = fieldId + "::" + val.toString();
                if (seen.contains(key)) return false;
            }
        }
        return true;
    }

    private void addToBatchSet(Map<String, String> uniqueFields, Map<String, Object> data, Set<String> seen) {
        for (String fieldId : uniqueFields.keySet()) {
            Object val = data.get(fieldId);
            if (val != null && !val.toString().isBlank()) {
                seen.add(fieldId + "::" + val.toString());
            }
        }
    }

    private String getCellValue(Cell cell) {
        if (cell == null) return "";
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue();
            case NUMERIC -> {
                if (DateUtil.isCellDateFormatted(cell)) {
                    yield cell.getLocalDateTimeCellValue().toString();
                }
                double val = cell.getNumericCellValue();
                if (val == Math.floor(val) && !Double.isInfinite(val)) {
                    yield String.valueOf((long) val);
                }
                yield String.valueOf(val);
            }
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
            case FORMULA -> {
                try {
                    yield String.valueOf(cell.getNumericCellValue());
                } catch (Exception e) {
                    try {
                        yield cell.getStringCellValue();
                    } catch (Exception e2) {
                        yield "";
                    }
                }
            }
            default -> "";
        };
    }

    public void addAttachment(UUID submissionId, FileAttachment attachment) {
        attachment.setSubmissionId(submissionId);
        fileAttachmentRepository.save(attachment);
    }

    private FormSubmissionResponse toResponse(FormSubmission submission) {
        List<FileAttachment> attachments = fileAttachmentRepository.findBySubmissionId(submission.getId());
        return FormSubmissionResponse.builder()
            .id(submission.getId())
            .formTemplateId(submission.getFormTemplateId())
            .submissionData(submission.getSubmissionData())
            .submittedAt(submission.getSubmittedAt())
            .submittedBy(submission.getSubmittedBy())
            .attachments(attachments.stream().map(this::toFileResponse).collect(Collectors.toList()))
            .build();
    }

    public byte[] exportCsv(UUID formTemplateId) {
        FormTemplate template = templateRepository.findById(formTemplateId)
            .orElseThrow(() -> new RuntimeException("Form template not found: " + formTemplateId));

        ObjectMapper mapper = new ObjectMapper();
        List<Map<String, Object>> configColumns = loadExportColumns(formTemplateId);
        List<String> fieldIds = extractFieldIds(template.getSchemaJson());

        List<Map<String, Object>> columns = new ArrayList<>();
        if (configColumns != null && !configColumns.isEmpty()) {
            for (Map<String, Object> col : configColumns) {
                if (Boolean.FALSE.equals(col.get("enabled"))) continue;
                columns.add(col);
            }
        }
        if (columns.isEmpty()) {
            Map<String, Object> at = new LinkedHashMap<>();
            at.put("id", "submittedAt"); at.put("label", "Submitted At"); at.put("source", "meta");
            Map<String, Object> by = new LinkedHashMap<>();
            by.put("id", "submittedBy"); by.put("label", "Submitted By"); by.put("source", "meta");
            columns.add(at);
            columns.add(by);
            for (String id : fieldIds) {
                Map<String, Object> c = new LinkedHashMap<>();
                c.put("id", id); c.put("label", id); c.put("source", "field");
                columns.add(c);
            }
        }

        StringBuilder csv = new StringBuilder();
        StringBuilder header = new StringBuilder();
        for (int i = 0; i < columns.size(); i++) {
            if (i > 0) header.append(',');
            header.append(escapeCsv(String.valueOf(columns.get(i).getOrDefault("label", columns.get(i).get("id")))));
        }
        csv.append(header).append("\n");

        List<FormSubmission> submissions = submissionRepository.findByFormTemplateIdOrderBySubmittedAtDesc(formTemplateId);
        for (FormSubmission sub : submissions) {
            Map<String, Object> data = new HashMap<>();
            try {
                data = mapper.readValue(sub.getSubmissionData(), new TypeReference<Map<String, Object>>() {});
            } catch (Exception ignored) {}
            StringBuilder row = new StringBuilder();
            for (int i = 0; i < columns.size(); i++) {
                if (i > 0) row.append(',');
                Map<String, Object> col = columns.get(i);
                String id = String.valueOf(col.get("id"));
                String source = String.valueOf(col.getOrDefault("source", "field"));
                Object val;
                if ("meta".equals(source)) {
                    val = "submittedAt".equals(id)
                        ? (sub.getSubmittedAt() == null ? "" : sub.getSubmittedAt().toString())
                        : Optional.ofNullable(sub.getSubmittedBy()).orElse("");
                } else {
                    val = data.get(id);
                }
                row.append(escapeCsv(val == null ? "" : val.toString()));
            }
            csv.append(row).append("\n");
        }

        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    private String escapeCsv(String value) {
        if (value == null) return "";
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    private List<Map<String, Object>> loadExportColumns(UUID formTemplateId) {
        return exportConfigRepository.findByFormTemplateId(formTemplateId)
            .map(config -> {
                try {
                    ObjectMapper mapper = new ObjectMapper();
                    return mapper.readValue(config.getColumnsJson(), new TypeReference<List<Map<String, Object>>>() {});
                } catch (Exception ignored) {
                    return null;
                }
            })
            .orElse(null);
    }

    private List<String> extractFieldIds(String schemaJson) {
        List<String> ids = new ArrayList<>();
        if (schemaJson == null || schemaJson.isBlank()) return ids;
        try {
            ObjectMapper mapper = new ObjectMapper();
            Map<String, Object> schema = mapper.readValue(schemaJson, new TypeReference<Map<String, Object>>() {});
            List<Map<String, Object>> steps = (List<Map<String, Object>>) schema.get("steps");
            if (steps != null) {
                for (Map<String, Object> step : steps) {
                    List<Map<String, Object>> fields = (List<Map<String, Object>>) step.get("fields");
                    if (fields != null) {
                        for (Map<String, Object> field : fields) {
                            collectFieldIds(field, ids);
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return ids;
    }

    @SuppressWarnings("unchecked")
    private void collectFieldIds(Map<String, Object> field, List<String> ids) {
        String id = (String) field.get("id");
        if (id != null) ids.add(id);
        List<Map<String, Object>> children = (List<Map<String, Object>>) field.get("fields");
        if (children != null) {
            for (Map<String, Object> child : children) {
                collectFieldIds(child, ids);
            }
        }
    }

    private Map<String, String> extractLabelToIdMap(String schemaJson) {
        Map<String, String> labelToId = new LinkedHashMap<>();
        if (schemaJson == null || schemaJson.isBlank()) return labelToId;
        try {
            ObjectMapper mapper = new ObjectMapper();
            Map<String, Object> schema = mapper.readValue(schemaJson, new TypeReference<Map<String, Object>>() {});
            List<Map<String, Object>> steps = (List<Map<String, Object>>) schema.get("steps");
            if (steps != null) {
                for (Map<String, Object> step : steps) {
                    List<Map<String, Object>> fields = (List<Map<String, Object>>) step.get("fields");
                    if (fields != null) {
                        for (Map<String, Object> field : fields) {
                            collectLabelToId(field, labelToId);
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return labelToId;
    }

    @SuppressWarnings("unchecked")
    private void collectLabelToId(Map<String, Object> field, Map<String, String> result) {
        String id = (String) field.get("id");
        String label = (String) field.get("label");
        boolean isUnique = Boolean.TRUE.equals(field.get("unique"));
        if (id != null) {
            result.putIfAbsent(id, id);
            if (label != null && !label.isBlank()) {
                String existing = result.get(label);
                if (existing == null || (isUnique && !existing.equals(id))) {
                    result.put(label, id);
                }
            }
        }
        List<Map<String, Object>> children = (List<Map<String, Object>>) field.get("fields");
        if (children != null) {
            for (Map<String, Object> child : children) {
                collectLabelToId(child, result);
            }
        }
    }

    private Map<String, String> extractUniqueFields(String schemaJson) {
        Map<String, String> unique = new LinkedHashMap<>();
        if (schemaJson == null || schemaJson.isBlank()) return unique;
        try {
            ObjectMapper mapper = new ObjectMapper();
            Map<String, Object> schema = mapper.readValue(schemaJson, new TypeReference<Map<String, Object>>() {});
            List<Map<String, Object>> steps = (List<Map<String, Object>>) schema.get("steps");
            if (steps != null) {
                for (Map<String, Object> step : steps) {
                    List<Map<String, Object>> fields = (List<Map<String, Object>>) step.get("fields");
                    if (fields != null) {
                        for (Map<String, Object> field : fields) {
                            collectUniqueFields(field, unique);
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return unique;
    }

    @SuppressWarnings("unchecked")
    private void collectUniqueFields(Map<String, Object> field, Map<String, String> result) {
        if (Boolean.TRUE.equals(field.get("unique"))) {
            String id = (String) field.get("id");
            String label = (String) field.get("label");
            if (id != null) result.put(id, label != null ? label : id);
        }
        List<Map<String, Object>> children = (List<Map<String, Object>>) field.get("fields");
        if (children != null) {
            for (Map<String, Object> child : children) {
                collectUniqueFields(child, result);
            }
        }
    }

    private FileAttachmentResponse toFileResponse(FileAttachment file) {
        return FileAttachmentResponse.builder()
            .id(file.getId())
            .submissionId(file.getSubmissionId())
            .fileName(file.getFileName())
            .fieldName(file.getFieldName())
            .blobUrl(file.getBlobUrl())
            .fileSize(file.getFileSize())
            .mimeType(file.getMimeType())
            .uploadedAt(file.getUploadedAt())
            .build();
    }
}
