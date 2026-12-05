package com.generalform.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.generalform.dto.ExportConfigRequest;
import com.generalform.dto.ExportConfigResponse;
import com.generalform.dto.FormTemplateRequest;
import com.generalform.dto.FormTemplateResponse;
import com.generalform.service.FormTemplateService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/forms")
@RequiredArgsConstructor
public class FormTemplateController {

    private final FormTemplateService service;

    @PostMapping("/import")
    public ResponseEntity<Map<String, Object>> importTemplate(@RequestParam("file") MultipartFile file) throws Exception {
        String json = new String(file.getBytes());
        ObjectMapper mapper = new ObjectMapper();
        Map<String, Object> data = mapper.readValue(json, Map.class);
        FormTemplateRequest request = FormTemplateRequest.builder()
            .name((String) data.getOrDefault("name", file.getOriginalFilename()))
            .description((String) data.getOrDefault("description", ""))
            .schemaJson(mapper.writeValueAsString(data.getOrDefault("schema", data.get("schemaJson"))))
            .build();
        FormTemplateResponse response = service.create(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", response.getId(), "name", response.getName()));
    }

    @PostMapping
    public ResponseEntity<FormTemplateResponse> create(@Valid @RequestBody FormTemplateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(request));
    }

    @GetMapping
    public ResponseEntity<List<FormTemplateResponse>> getAll() {
        return ResponseEntity.ok(service.getAll());
    }

    @GetMapping("/{id}")
    public ResponseEntity<FormTemplateResponse> getById(@PathVariable UUID id) {
        return ResponseEntity.ok(service.getById(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<FormTemplateResponse> update(@PathVariable UUID id, @Valid @RequestBody FormTemplateRequest request) {
        return ResponseEntity.ok(service.update(id, request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/{id}/toggle-active")
    public ResponseEntity<FormTemplateResponse> toggleActive(@PathVariable UUID id) {
        return ResponseEntity.ok(service.toggleActive(id));
    }

    @PutMapping("/{id}/active")
    public ResponseEntity<FormTemplateResponse> setActive(
            @PathVariable UUID id,
            @RequestParam boolean active) {
        return ResponseEntity.ok(service.setActive(id, active));
    }

    @GetMapping("/{id}/export-config")
    public ResponseEntity<ExportConfigResponse> getExportConfig(@PathVariable UUID id) {
        return ResponseEntity.ok(service.getExportConfig(id));
    }

    @PutMapping("/{id}/export-config")
    public ResponseEntity<ExportConfigResponse> saveExportConfig(
            @PathVariable UUID id,
            @RequestBody ExportConfigRequest request) {
        return ResponseEntity.ok(service.saveExportConfig(id, request));
    }

    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<Map<String, Object>> handleRuntime(RuntimeException ex) {
        String msg = ex.getMessage() != null ? ex.getMessage() : "Internal error";
        if (msg.contains("Form template not found")) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", msg, "status", 404));
        }
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("error", msg, "status", 500));
    }
}
