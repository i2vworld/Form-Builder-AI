package com.generalform.controller;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * File-based editor for email-esi.html
 * Separate from DB-backed templates. Directly reads/writes
 * backend/src/main/resources/templates/email-esi.html
 * No DB usage.
 */
@Slf4j
@RestController
@RequestMapping("/api/admin/templates/email-esi")
public class EsiTemplateFileController {

    private static final String TEMPLATE_FILE = "email-esi.html";
    private static final String TEMPLATE_CLASSPATH = "templates/" + TEMPLATE_FILE;

    @Value("${app.templates.path:/home/templates}")
    private String mountPath;

    private Path resolveTemplatePath() {
        // 1. Mount path (Azure: /home/templates) — highest priority for file editor
        String mount = mountPath != null ? mountPath.replace("file:", "").trim() : "";
        if (!mount.isBlank()) {
            Path mountFile = Paths.get(mount, TEMPLATE_FILE).toAbsolutePath().normalize();
            if (Files.exists(mountFile)) {
                log.info("[ESI-TEMPLATE-FILE] resolved via mountPath {}: {}", mount, mountFile);
                return mountFile;
            }
            // In Azure, directory may exist but file not yet created — still prefer mount for writes
            Path mountDir = Paths.get(mount).toAbsolutePath().normalize();
            if (Files.exists(mountDir) && Files.isDirectory(mountDir)) {
                log.info("[ESI-TEMPLATE-FILE] mount dir exists, using mountFile for create: {}", mountFile);
                return mountFile;
            }
        }
        // 2. Local dev candidates
        String[] candidates = {
                "backend/src/main/resources/templates/" + TEMPLATE_FILE,
                "src/main/resources/templates/" + TEMPLATE_FILE,
                "templates/" + TEMPLATE_FILE,
                System.getProperty("user.dir") + "/backend/src/main/resources/templates/" + TEMPLATE_FILE,
                System.getProperty("user.dir") + "/src/main/resources/templates/" + TEMPLATE_FILE
        };
        for (String p : candidates) {
            Path path = Paths.get(p).toAbsolutePath().normalize();
            if (Files.exists(path)) {
                log.info("[ESI-TEMPLATE-FILE] resolved path: {}", path);
                return path;
            }
        }
        // Fallback: try classpath resource location (for read-only jar case, write to temp)
        try {
            ClassPathResource res = new ClassPathResource(TEMPLATE_CLASSPATH);
            if (res.exists()) {
                // In jar, classpath resource is inside jar - not writable.
                // Try to resolve to filesystem via URL if possible
                try {
                    Path cpPath = Paths.get(res.getURI());
                    if (Files.exists(cpPath)) {
                        log.info("[ESI-TEMPLATE-FILE] resolved via classpath URI: {}", cpPath);
                        return cpPath;
                    }
                } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {}

        // Default to mount path for creation (Azure) or dev path (local)
        String defaultDir = (mount != null && !mount.isBlank()) ? mount : "backend/src/main/resources/templates";
        Path defaultPath = Paths.get(defaultDir, TEMPLATE_FILE).toAbsolutePath().normalize();
        log.warn("[ESI-TEMPLATE-FILE] no existing file found, defaulting to {}", defaultPath);
        return defaultPath;
    }

    @GetMapping(value = "/file", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> getTemplateFile() {
        try {
            Path path = resolveTemplatePath();
            String content;
            if (Files.exists(path)) {
                content = Files.readString(path, StandardCharsets.UTF_8);
            } else {
                // Fallback to classpath read
                ClassPathResource res = new ClassPathResource(TEMPLATE_CLASSPATH);
                if (!res.exists()) {
                    return ResponseEntity.status(HttpStatus.NOT_FOUND)
                            .body(Map.of("error", "Template file not found", "path", path.toString()));
                }
                content = new String(res.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            }
            return ResponseEntity.ok(Map.of(
                    "fileName", TEMPLATE_FILE,
                    "path", path.toString(),
                    "content", content,
                    "size", content.length()
            ));
        } catch (IOException e) {
            log.error("[ESI-TEMPLATE-FILE] read error: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("error", e.getMessage()));
        }
    }

    @PutMapping(value = "/file", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> saveTemplateFile(@RequestBody Map<String, String> body) {
        String content = body.get("content");
        if (content == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "Missing 'content' field"));
        }
        // Lenient validation: allow fragments (TinyMCE) — wrap if needed
        if (content.isBlank() || content.trim().length() < 50) {
            return ResponseEntity.badRequest().body(Map.of("error", "Content is empty or too short"));
        }
        // Auto-wrap fragment if <html> missing (TinyMCE body-only)
        String lower = content.toLowerCase();
        if (!lower.contains("<html")) {
            if (!lower.contains("<body")) {
                content = "<!DOCTYPE html>\n<html xmlns:th=\"http://www.thymeleaf.org\" lang=\"en\">\n<head><meta charset=\"UTF-8\" /></head>\n<body style=\"margin:0;padding:0;background:#f4f5f7;\">\n" + content + "\n</body>\n</html>";
            } else {
                // Has <body> but no <html> — wrap
                content = "<!DOCTYPE html>\n<html xmlns:th=\"http://www.thymeleaf.org\" lang=\"en\">\n" + content + "\n</html>";
                if (!lower.contains("<head")) {
                    content = content.replace("<html[^>]*>", "<html xmlns:th=\"http://www.thymeleaf.org\" lang=\"en\">\n<head><meta charset=\"UTF-8\" /></head>");
                }
            }
        }
        try {
            Path path = resolveTemplatePath();
            // Ensure parent exists
            Files.createDirectories(path.getParent());

            // Backup existing if present
            if (Files.exists(path)) {
                String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
                Path backup = path.resolveSibling(TEMPLATE_FILE + ".bak." + timestamp);
                Files.copy(path, backup, StandardCopyOption.REPLACE_EXISTING);
                log.info("[ESI-TEMPLATE-FILE] backup created: {}", backup);
            }

            Files.writeString(path, content, StandardCharsets.UTF_8);
            log.info("[ESI-TEMPLATE-FILE] saved {} bytes to {}", content.length(), path);

            // Also try to overwrite target/classes for immediate reload in dev
            try {
                Path targetPath = Paths.get("target/classes/templates/" + TEMPLATE_FILE).toAbsolutePath().normalize();
                if (Files.exists(targetPath.getParent())) {
                    Files.createDirectories(targetPath.getParent());
                    Files.writeString(targetPath, content, StandardCharsets.UTF_8);
                    log.info("[ESI-TEMPLATE-FILE] also updated target/classes: {}", targetPath);
                }
                Path altTarget = Paths.get("target/classes/templates/" + TEMPLATE_FILE).toAbsolutePath().normalize();
                if (Files.exists(altTarget.getParent())) {
                    Files.writeString(altTarget, content, StandardCharsets.UTF_8);
                    log.info("[ESI-TEMPLATE-FILE] also updated alt target: {}", altTarget);
                }
            } catch (Exception ex) {
                log.warn("[ESI-TEMPLATE-FILE] target update skipped: {}", ex.getMessage());
            }

            return ResponseEntity.ok(Map.of(
                    "message", "Template saved successfully",
                    "path", path.toString(),
                    "size", content.length()
            ));
        } catch (IOException e) {
            log.error("[ESI-TEMPLATE-FILE] write error: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping(value = "/file/raw", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> getTemplateRaw() {
        try {
            Path path = resolveTemplatePath();
            String content;
            if (Files.exists(path)) {
                content = Files.readString(path, StandardCharsets.UTF_8);
            } else {
                ClassPathResource res = new ClassPathResource(TEMPLATE_CLASSPATH);
                content = new String(res.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            }
            return ResponseEntity.ok().contentType(MediaType.TEXT_HTML).body(content);
        } catch (IOException e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Error: " + e.getMessage());
        }
    }
}
