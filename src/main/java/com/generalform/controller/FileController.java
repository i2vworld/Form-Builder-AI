package com.generalform.controller;

import com.generalform.dto.SasUrlResponse;
import com.generalform.entity.FileAttachment;
import com.generalform.entity.FormSubmission;
import com.generalform.entity.FormTemplate;
import com.generalform.repository.FileAttachmentRepository;
import com.generalform.repository.FormSubmissionRepository;
import com.generalform.repository.FormTemplateRepository;
import com.generalform.service.FileStorageService;
import com.generalform.service.FormSubmissionService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@Slf4j
@RestController
@RequestMapping("/api/files")
@RequiredArgsConstructor
public class FileController {

    private final FileStorageService storageService;
    private final FormSubmissionService submissionService;
    private final FileAttachmentRepository fileAttachmentRepository;
    private final FormSubmissionRepository formSubmissionRepository;
    private final FormTemplateRepository formTemplateRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @GetMapping("/proxy")
    public ResponseEntity<Resource> proxyFile(@RequestParam("u") String b64,
                                               @RequestParam(value = "download", defaultValue = "false") boolean download) {
        String url = new String(java.util.Base64.getDecoder().decode(b64));
        Resource resource = storageService.loadFile(url);
        if (resource == null || !resource.exists()) {
            return ResponseEntity.notFound().build();
        }
        String filename = url.substring(url.lastIndexOf('/') + 1);
        int qIdx = filename.indexOf('?');
        if (qIdx > 0) filename = filename.substring(0, qIdx);
        String ext = filename.contains(".") ? filename.substring(filename.lastIndexOf('.') + 1).toLowerCase() : "";
        MediaType mime = switch (ext) {
            case "jpg", "jpeg" -> MediaType.IMAGE_JPEG;
            case "png" -> MediaType.IMAGE_PNG;
            case "gif" -> MediaType.IMAGE_GIF;
            case "webp" -> MediaType.valueOf("image/webp");
            case "pdf" -> MediaType.APPLICATION_PDF;
            default -> MediaType.APPLICATION_OCTET_STREAM;
        };
        String disposition = download ? "attachment" : "inline";
        return ResponseEntity.ok()
            .contentType(mime)
            .header("Content-Disposition", disposition + "; filename=\"" + URLEncoder.encode(filename, StandardCharsets.UTF_8) + "\"")
            .body(resource);
    }

    @PostMapping("/upload")
    public ResponseEntity<SasUrlResponse> uploadFile(@RequestParam("file") MultipartFile file,
                                                      @RequestParam(value = "folder", required = false) String folderName) throws IOException {
        SasUrlResponse response;
        if (folderName != null && !folderName.isBlank()) {
            response = storageService.uploadFile(file, sanitizePath(folderName));
        } else {
            response = storageService.uploadFile(file);
        }
        return ResponseEntity.ok(response);
    }

    @PostMapping("/upload/{submissionId}")
    public ResponseEntity<?> uploadFile(
            @PathVariable UUID submissionId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "fieldName", required = false) String fieldName) {
        try {
            String uniqueKey = findUniqueFieldValue(submissionId);
            String rootFolder = (uniqueKey != null && !uniqueKey.isBlank())
                ? sanitizePath(uniqueKey)
                : submissionId.toString();
            String fieldFolderSource = (fieldName != null && !fieldName.isBlank())
                ? resolveFieldLabel(submissionId, fieldName)
                : null;
            String folderName;
            if (fieldFolderSource != null && !fieldFolderSource.isBlank()) {
                folderName = rootFolder + "/" + sanitizePath(fieldFolderSource);
            } else {
                folderName = rootFolder;
            }

            log.info("uploadToSubmission submissionId={} uniqueKey={} fieldName={} folderName={} file={} size={}",
                submissionId, uniqueKey, fieldName, folderName, file.getOriginalFilename(), file.getSize());

            SasUrlResponse response = storageService.uploadFile(file, resolveContainerName(submissionId), folderName);

            FileAttachment attachment = FileAttachment.builder()
                .submissionId(submissionId)
                .fileName(response.getFileName())
                .fieldName(fieldName)
                .blobUrl(response.getBlobUrl())
                .fileSize(file.getSize())
                .mimeType(file.getContentType())
                .build();

            submissionService.addAttachment(submissionId, attachment);

            log.info("uploadToSubmission success submissionId={} blobUrl={}", submissionId, response.getBlobUrl());
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            log.error("uploadToSubmission failed submissionId={} fieldName={} file={}", submissionId, fieldName, file.getOriginalFilename(), e);
            return ResponseEntity.status(500).body(Map.of("message", e.getClass().getSimpleName() + ": " + (e.getMessage() != null ? e.getMessage() : "Upload failed")));
        }
    }

    private String resolveContainerName(UUID submissionId) {
        Optional<FormSubmission> subOpt = formSubmissionRepository.findById(submissionId);
        if (subOpt.isEmpty()) return null;
        FormTemplate template = formTemplateRepository.findById(subOpt.get().getFormTemplateId()).orElse(null);
        if (template == null || template.getName() == null) return null;

        String slug = template.getName().toLowerCase()
            .replaceAll("[^a-z0-9]+", "-")
            .replaceAll("-{2,}", "-")
            .replaceAll("^-+|-+$", "");
        if (slug.length() > 63) slug = slug.substring(0, 63).replaceAll("-+$", "");
        return (slug.length() >= 3) ? slug : null;
    }

    private String resolveFieldLabel(UUID submissionId, String fieldId) {
        Optional<FormSubmission> subOpt = formSubmissionRepository.findById(submissionId);
        if (subOpt.isEmpty()) return null;

        FormTemplate template = formTemplateRepository.findById(subOpt.get().getFormTemplateId()).orElse(null);
        if (template == null) return null;

        Map<String, String> labels = extractFieldLabels(template.getSchemaJson());
        return labels.get(fieldId);
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> extractFieldLabels(String schemaJson) {
        Map<String, String> labels = new LinkedHashMap<>();
        if (schemaJson == null || schemaJson.isBlank()) return labels;
        try {
            Map<String, Object> schema = objectMapper.readValue(schemaJson, new TypeReference<Map<String, Object>>() {});
            List<Map<String, Object>> steps = (List<Map<String, Object>>) schema.get("steps");
            if (steps != null) {
                for (Map<String, Object> step : steps) {
                    collectAllFields((List<Map<String, Object>>) step.get("fields"), labels);
                }
            } else {
                collectAllFields((List<Map<String, Object>>) schema.get("fields"), labels);
            }
        } catch (Exception ignored) {}
        return labels;
    }

    @SuppressWarnings("unchecked")
    private void collectAllFields(List<Map<String, Object>> fields, Map<String, String> result) {
        if (fields == null) return;
        for (Map<String, Object> f : fields) {
            Object id = f.get("id");
            if (id != null && f.get("label") != null) {
                result.put(id.toString(), f.get("label").toString());
            }
            List<Map<String, Object>> children = (List<Map<String, Object>>) f.get("fields");
            if (children != null) collectAllFields(children, result);
        }
    }

    private String findUniqueFieldValue(UUID submissionId) {
        Optional<FormSubmission> subOpt = formSubmissionRepository.findById(submissionId);
        if (subOpt.isEmpty()) return null;

        FormSubmission sub = subOpt.get();

        FormTemplate template = formTemplateRepository.findById(sub.getFormTemplateId()).orElse(null);
        if (template == null) return null;

        Map<String, String> uniqueMap = extractUniqueFields(template.getSchemaJson());
        if (uniqueMap.isEmpty()) return null;

        try {
            Map<String, Object> data = objectMapper.readValue(
                sub.getSubmissionData(),
                new TypeReference<Map<String, Object>>() {});
            for (String fieldId : uniqueMap.keySet()) {
                Object val = data.get(fieldId);
                if (val != null && !val.toString().trim().isEmpty()) {
                    return val.toString().trim();
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> extractUniqueFields(String schemaJson) {
        Map<String, String> unique = new LinkedHashMap<>();
        if (schemaJson == null || schemaJson.isBlank()) return unique;
        try {
            Map<String, Object> schema = objectMapper.readValue(schemaJson, new TypeReference<Map<String, Object>>() {});
            List<Map<String, Object>> steps = (List<Map<String, Object>>) schema.get("steps");
            if (steps != null) {
                for (Map<String, Object> step : steps) {
                    List<Map<String, Object>> fields = (List<Map<String, Object>>) step.get("fields");
                    if (fields != null) collectUnique(fields, unique);
                }
            } else {
                collectUnique((List<Map<String, Object>>) schema.get("fields"), unique);
            }
        } catch (Exception ignored) {}
        return unique;
    }

    @SuppressWarnings("unchecked")
    private void collectUnique(List<Map<String, Object>> fields, Map<String, String> result) {
        if (fields == null) return;
        for (Map<String, Object> f : fields) {
            if (Boolean.TRUE.equals(f.get("unique"))) {
                result.put((String) f.get("id"), (String) f.get("label"));
            }
            List<Map<String, Object>> children = (List<Map<String, Object>>) f.get("fields");
            if (children != null) collectUnique(children, result);
        }
    }

    private String sanitizePath(String name) {
        if (name == null) return "file";
        String cleaned = name.replaceAll("[\\\\/]+", "-").trim();
        return cleaned.isEmpty() ? "file" : cleaned;
    }

    @DeleteMapping
    public ResponseEntity<Void> deleteFile(@RequestParam String blobUrl) {
        storageService.deleteFile(blobUrl);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/download/{submissionId}")
    public ResponseEntity<Resource> downloadAll(@PathVariable UUID submissionId,
                                                 @RequestParam(value = "name", required = false) String zipName) throws IOException {
        List<FileAttachment> attachments = fileAttachmentRepository.findBySubmissionId(submissionId);
        log.info("downloadAll submissionId={} attachments={} zipName={}", submissionId, attachments.size(), zipName);

        Set<String> seenNames = new HashSet<>();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int fileCount = 0;

        try (ZipOutputStream zos = new ZipOutputStream(baos)) {

            for (FileAttachment att : attachments) {
                log.info("downloadAll loading attachment blobUrl={}", att.getBlobUrl());
                Resource resource = storageService.loadFile(att.getBlobUrl());
                if (resource == null || !resource.exists()) {
                    log.warn("downloadAll attachment not found: {}", att.getBlobUrl());
                    continue;
                }
                String entryName = deduplicate(att.getFileName(), seenNames);
                zos.putNextEntry(new ZipEntry(entryName));
                try (InputStream is = resource.getInputStream()) {
                    byte[] buf = new byte[8192];
                    int len;
                    while ((len = is.read(buf)) > 0) {
                        zos.write(buf, 0, len);
                    }
                }
                zos.closeEntry();
                fileCount++;
                log.info("downloadAll added attachment: {}", att.getFileName());
            }

            Optional<FormSubmission> subOpt = formSubmissionRepository.findById(submissionId);
            if (subOpt.isPresent()) {
                try {
                    Map<String, Object> data = objectMapper.readValue(
                        subOpt.get().getSubmissionData(),
                        new TypeReference<Map<String, Object>>() {});
                    for (Map.Entry<String, Object> entry : data.entrySet()) {
                        Object val = entry.getValue();
                        if (val instanceof String s && isFileUrl(s)) {
                            log.info("downloadAll loading field {} = {}", entry.getKey(), s);
                            Resource resource = storageService.loadFile(s);
                            if (resource == null || !resource.exists()) {
                                log.warn("downloadAll field file not found: {} key={}", s, entry.getKey());
                                continue;
                            }
                            String fname = s.substring(s.lastIndexOf('/') + 1);
                            int qIdx = fname.indexOf('?');
                            if (qIdx > 0) fname = fname.substring(0, qIdx);
                            if (fname.isEmpty()) fname = "file_" + fileCount;
                            String entryName = deduplicate(fname, seenNames);
                            zos.putNextEntry(new ZipEntry(entryName));
                            try (InputStream is = resource.getInputStream()) {
                                byte[] buf = new byte[8192];
                                int len;
                                while ((len = is.read(buf)) > 0) {
                                    zos.write(buf, 0, len);
                                }
                            }
                            zos.closeEntry();
                            fileCount++;
                            log.info("downloadAll added field file: {} key={}", fname, entry.getKey());
                        }
                    }
                } catch (Exception e) {
                    log.warn("Failed to parse submissionData for submission {}", submissionId, e);
                }
            }
        }

        if (fileCount == 0) {
            log.warn("downloadAll no files found for submission {}", submissionId);
            return ResponseEntity.notFound().build();
        }
        log.info("downloadAll zipped {} files for submission {}", fileCount, submissionId);

        if (fileCount == 1) {
            byte[] bytes = baos.toByteArray();
            ByteArrayResource resource = new ByteArrayResource(bytes);
            String singleName = seenNames.isEmpty() ? "download" : seenNames.iterator().next();
            return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + URLEncoder.encode(singleName, StandardCharsets.UTF_8) + "\"")
                .body(resource);
        }

        ByteArrayResource resource = new ByteArrayResource(baos.toByteArray());
        String outName = (zipName != null && !zipName.isBlank())
            ? sanitizeZipName(zipName) + "_files.zip"
            : "submission_" + submissionId + "_files.zip";
        return ResponseEntity.ok()
            .contentType(MediaType.valueOf("application/zip"))
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + URLEncoder.encode(outName, StandardCharsets.UTF_8) + "\"")
            .body(resource);
    }

    private String sanitizeZipName(String name) {
        return name.replaceAll("[^a-zA-Z0-9_\\-\\s]", "").replaceAll("\\s+", "_");
    }

    private boolean isFileUrl(String value) {
        if (value == null || value.isBlank()) return false;
        return value.startsWith("/uploads/") || (value.startsWith("https://") && value.contains("blob.core.windows.net/"));
    }

    private String deduplicate(String name, Set<String> seen) {
        String base = name;
        int c = 1;
        while (!seen.add(name)) {
            int dot = base.lastIndexOf('.');
            if (dot > 0) {
                name = base.substring(0, dot) + "_" + c + base.substring(dot);
            } else {
                name = base + "_" + c;
            }
            c++;
        }
        return name;
    }
}
