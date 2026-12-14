package com.generalform.service;

import com.generalform.config.CacheConfig;
import com.generalform.dto.ExportConfigRequest;
import com.generalform.dto.ExportConfigResponse;
import com.generalform.dto.FormTemplateRequest;
import com.generalform.dto.FormTemplateResponse;
import com.generalform.entity.FormExportConfig;
import com.generalform.entity.FormTemplate;
import com.generalform.repository.FormExportConfigRepository;
import com.generalform.repository.FormTemplateRepository;
import com.generalform.repository.FormSubmissionRepository;
import com.generalform.repository.FileAttachmentRepository;
import com.generalform.ticket.TicketRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional
public class FormTemplateService {

    private final FormTemplateRepository repository;
    private final FormSubmissionRepository submissionRepository;
    private final FileAttachmentRepository fileAttachmentRepository;
    private final FormExportConfigRepository exportConfigRepository;
    private final TicketRepository ticketRepository;
    private final ObjectMapper objectMapper;

    @CacheEvict(cacheNames = CacheConfig.FORMS, allEntries = true)
    public FormTemplateResponse create(FormTemplateRequest request) {
        FormTemplate template = FormTemplate.builder()
            .name(request.getName())
            .description(request.getDescription())
            .schemaJson(request.getSchemaJson())
            .build();
        template = repository.save(template);
        return toResponse(template);
    }

    @Transactional(readOnly = true)
    public List<FormTemplateResponse> getAll() {
        return repository.findAllByOrderByCreatedAtDesc().stream()
            .map(this::toResponse)
            .collect(Collectors.toList());
    }

    @CacheEvict(cacheNames = CacheConfig.FORMS, allEntries = true)
    public FormTemplateResponse toggleActive(UUID id) {
        FormTemplate template = repository.findById(id)
            .orElseThrow(() -> new RuntimeException("Form template not found: " + id));
        template.setActive(!template.isActive());
        template = repository.save(template);
        return toResponse(template);
    }

    public FormTemplateResponse setActive(UUID id, boolean active) {
        FormTemplate template = repository.findById(id)
            .orElseThrow(() -> new RuntimeException("Form template not found: " + id));
        template.setActive(active);
        template = repository.save(template);
        return toResponse(template);
    }

    public boolean isActive(UUID id) {
        return repository.findById(id)
            .map(FormTemplate::isActive)
            .orElse(false);
    }

    @Cacheable(cacheNames = CacheConfig.FORMS, key = "#id")
    @Transactional(readOnly = true)
    public FormTemplateResponse getById(UUID id) {
        FormTemplate template = repository.findById(id)
            .orElseThrow(() -> new RuntimeException("Form template not found: " + id));
        return toResponse(template);
    }

    @CacheEvict(cacheNames = CacheConfig.FORMS, allEntries = true)
    public FormTemplateResponse update(UUID id, FormTemplateRequest request) {
        FormTemplate template = repository.findById(id)
            .orElseThrow(() -> new RuntimeException("Form template not found: " + id));
        template.setName(request.getName());
        template.setDescription(request.getDescription());
        template.setSchemaJson(request.getSchemaJson());
        template = repository.save(template);
        return toResponse(template);
    }

    @CacheEvict(cacheNames = {CacheConfig.FORMS, CacheConfig.EXPORT_CONFIGS}, allEntries = true)
    public void delete(UUID id) {
        FormTemplate template = repository.findById(id)
            .orElseThrow(() -> new RuntimeException("Form template not found: " + id));
        ticketRepository.deleteByFormTemplateId(id);
        List<com.generalform.entity.FormSubmission> submissions = submissionRepository.findByFormTemplateIdOrderBySubmittedAtDesc(id);
        for (com.generalform.entity.FormSubmission sub : submissions) {
            fileAttachmentRepository.deleteBySubmissionId(sub.getId());
        }
        submissionRepository.deleteByFormTemplateId(id);
        exportConfigRepository.deleteByFormTemplateId(id);
        repository.delete(template);
    }

    @Cacheable(cacheNames = CacheConfig.EXPORT_CONFIGS, key = "#formId")
    @Transactional(readOnly = true)
    public ExportConfigResponse getExportConfig(UUID formId) {
        return exportConfigRepository.findByFormTemplateId(formId)
            .map(config -> ExportConfigResponse.builder()
                .formTemplateId(formId)
                .columns(deserializeList(config.getColumnsJson()))
                .sheets(deserializeList(config.getSheetsJson()))
                .expandArrayRows(config.getExpandArrayRows())
                .showFieldsUsed(config.getShowFieldsUsed())
                .summaryFields(deserializeStringList(config.getSummaryFieldsJson()))
                .summaryExtraCols(deserializeStringList(config.getSummaryExtraColsJson()))
                .updatedAt(config.getUpdatedAt())
                .build())
            .orElseGet(() -> ExportConfigResponse.builder()
                .formTemplateId(formId)
                .columns(new ArrayList<>())
                .sheets(new ArrayList<>())
                .expandArrayRows(true)
                .showFieldsUsed(true)
                .summaryFields(new ArrayList<>())
                .summaryExtraCols(new ArrayList<>())
                .build());
    }

    @CacheEvict(cacheNames = CacheConfig.EXPORT_CONFIGS, key = "#formId")
    public ExportConfigResponse saveExportConfig(UUID formId, ExportConfigRequest request) {
        FormExportConfig config = exportConfigRepository.findByFormTemplateId(formId)
            .orElseGet(() -> FormExportConfig.builder().formTemplateId(formId).build());
        config.setColumnsJson(serializeList(request.getColumns()));
        config.setSheetsJson(serializeList(request.getSheets()));
        config.setExpandArrayRows(request.getExpandArrayRows());
        config.setShowFieldsUsed(request.getShowFieldsUsed());
        config.setSummaryFieldsJson(serializeStringList(request.getSummaryFields()));
        config.setSummaryExtraColsJson(serializeStringList(request.getSummaryExtraCols()));
        config = exportConfigRepository.save(config);
        return ExportConfigResponse.builder()
            .formTemplateId(formId)
            .columns(request.getColumns() == null ? new ArrayList<>() : request.getColumns())
            .sheets(request.getSheets() == null ? new ArrayList<>() : request.getSheets())
            .expandArrayRows(request.getExpandArrayRows())
            .showFieldsUsed(request.getShowFieldsUsed())
            .summaryFields(request.getSummaryFields() == null ? new ArrayList<>() : request.getSummaryFields())
            .summaryExtraCols(request.getSummaryExtraCols() == null ? new ArrayList<>() : request.getSummaryExtraCols())
            .updatedAt(config.getUpdatedAt())
            .build();
    }

    private String serializeList(List<Map<String, Object>> list) {
        try {
            return objectMapper.writeValueAsString(list == null ? List.of() : list);
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Failed to serialize list", e);
        }
    }

    private List<Map<String, Object>> deserializeList(String json) {
        if (json == null || json.isBlank()) return new ArrayList<>();
        try {
            return objectMapper.readValue(json, new TypeReference<List<Map<String, Object>>>() {});
        } catch (JsonProcessingException e) {
            return new ArrayList<>();
        }
    }

    private String serializeStringList(List<String> list) {
        try {
            return objectMapper.writeValueAsString(list == null ? List.of() : list);
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Failed to serialize string list", e);
        }
    }

    private List<String> deserializeStringList(String json) {
        if (json == null || json.isBlank()) return new ArrayList<>();
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {});
        } catch (JsonProcessingException e) {
            return new ArrayList<>();
        }
    }

    private FormTemplateResponse toResponse(FormTemplate template) {
        return FormTemplateResponse.builder()
            .id(template.getId())
            .name(template.getName())
            .description(template.getDescription())
            .schemaJson(template.getSchemaJson())
            .createdAt(template.getCreatedAt())
            .updatedAt(template.getUpdatedAt())
            .active(template.isActive())
            .build();
    }
}
