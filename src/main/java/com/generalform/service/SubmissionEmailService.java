package com.generalform.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.generalform.dto.EmailResponseTemplateDto;
import com.generalform.dto.SubmissionEmailPayload;
import com.generalform.entity.FormSubmission;
import com.generalform.entity.FormTemplate;
import com.generalform.repository.FormSubmissionRepository;
import com.generalform.repository.FormTemplateRepository;
import com.generalform.service.incomplete.EmailResolver;
import com.generalform.service.incomplete.FieldValueResolver;
import com.generalform.service.incomplete.FormSchemaParser;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Year;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class SubmissionEmailService {

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a", Locale.ENGLISH);
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final int MAX_VALUE_LENGTH = 400;

    private final JavaMailSender mailSender;
    private final SpringTemplateEngine templateEngine;
    private final ObjectMapper objectMapper;
    private final EmailResponseTemplateCatalog templateCatalog;
    private final FormTemplateRepository formTemplateRepository;
    private final FormSubmissionRepository submissionRepository;

    @Value("${app.email.from:${spring.mail.username:}}")
    private String fromAddress;

    @Value("${app.email.from-name:I2V Team}")
    private String fromName;

    public List<EmailResponseTemplateDto> listTemplates() {
        return templateCatalog.list();
    }

    public String preview(UUID formId, String templateId, UUID submissionId) {
        FormTemplate form = formTemplateRepository.findById(formId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Form not found: " + formId));

        Map<String, Object> schema = parseObject(form.getSchemaJson());
        Map<String, Object> config = asMap(schema.get("emailResponse"));
        String id = firstNonBlank(templateId,
                config != null ? str(config.get("templateId")) : null,
                templateCatalog.defaultId());
        EmailResponseTemplateDto template = templateCatalog.get(id);
        if (template == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Email template not found: " + id);
        }

        Map<String, Object> data;
        String submittedBy;
        LocalDateTime submittedAt;
        boolean update = false;

        if (submissionId != null) {
            FormSubmission submission = submissionRepository.findByIdAndFormTemplateId(submissionId, formId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Submission not found: " + submissionId));
            data = parseObject(submission.getSubmissionData());
            submittedBy = submission.getSubmittedBy();
            submittedAt = submission.getSubmittedAt();
        } else {
            data = sampleData(FormSchemaParser.extractActionFields(form.getSchemaJson(), objectMapper));
            submittedBy = "sample@example.com";
            submittedAt = LocalDateTime.now();
        }

        Context ctx = buildContext(form.getName(), form.getSchemaJson(), data, submittedBy, submittedAt, update, submissionId);
        return templateEngine.process("email-responses/" + template.id(), ctx);
    }

    public void send(SubmissionEmailPayload payload) {
        try {
            Map<String, Object> schema = parseObject(payload.schemaJson());
            Map<String, Object> config = asMap(schema.get("emailResponse"));
            if (config == null || !asBoolean(config.get("enabled"), false)) return;
            if (payload.update() && !asBoolean(config.get("sendOnUpdate"), true)) return;

            String templateId = firstNonBlank(str(config.get("templateId")), templateCatalog.defaultId());
            EmailResponseTemplateDto template = templateCatalog.get(templateId);
            if (template == null) {
                log.warn("Skipping submission email for form {}: template '{}' not found", payload.formTemplateId(), templateId);
                return;
            }

            String effectiveFrom = (fromAddress == null || fromAddress.isBlank())
                    ? System.getenv("MAIL_USERNAME")
                    : fromAddress;
            if (effectiveFrom == null || effectiveFrom.isBlank()) {
                log.warn("Skipping submission email for form {}: from address is not configured", payload.formTemplateId());
                return;
            }

            Map<String, Object> data = parseObject(payload.submissionData());
            Set<String> recipients = new LinkedHashSet<>();

            Map<String, Object> effective = effectiveConfig(config, templateId);
            if (asBoolean(effective.get("sendToSubmitter"), true)) {
                List<String> fieldIds = resolveRecipientFieldIds(effective, schema);
                for (String fieldId : fieldIds) {
                    String email = EmailResolver.resolvePersonEmail(data, fieldId, payload.submittedBy(), objectMapper);
                    addIfEmail(recipients, email);
                }
                if (fieldIds.isEmpty()) {
                    String email = EmailResolver.resolvePersonEmail(data, null, payload.submittedBy(), objectMapper);
                    addIfEmail(recipients, email);
                }
                if (recipients.isEmpty()) addIfEmail(recipients, payload.submittedBy());
            }

            Object fixed = effective.get("fixedRecipients");
            if (fixed instanceof Collection<?> values) {
                for (Object value : values) addIfEmail(recipients, str(value));
            }

            addConditionalRecipients(recipients, effective, data);

            if (recipients.isEmpty()) {
                log.warn("Skipping submission email for form {} template {}: no valid recipients (recipientFieldIds={}, submittedBy='{}', fixedRecipients={})",
                        payload.formTemplateId(), templateId, effective.get("recipientFieldIds"), payload.submittedBy(), effective.get("fixedRecipients"));
                return;
            }

            Context ctx = buildContext(payload.formName(), payload.schemaJson(), data,
                    payload.submittedBy(), payload.submittedAt(), payload.update(), payload.submissionId());
            String html = templateEngine.process("email-responses/" + template.id(), ctx);
            String subject = template.subject().replace("{formName}", nullTo(payload.formName(), "Form"));

            for (String recipient : recipients) {
                sendHtml(effectiveFrom, recipient, subject, html);
            }
        } catch (Exception e) {
            log.error("Failed to send submission email for form {}: {}", payload.formTemplateId(), e.getMessage(), e);
        }
    }

    private Context buildContext(String formName, String schemaJson, Map<String, Object> data,
                                 String submittedBy, LocalDateTime submittedAt, boolean update, UUID submissionId) {
        List<Map<String, Object>> rows = buildRows(schemaJson, data);
        Context ctx = new Context();
        ctx.setVariable("formName", nullTo(formName, "Form"));
        ctx.setVariable("submissionId", submissionId != null ? submissionId.toString() : "");
        ctx.setVariable("submittedAt", submittedAt != null ? submittedAt.format(DATE_TIME) : "");
        ctx.setVariable("submittedBy", nullTo(submittedBy, ""));
        ctx.setVariable("isUpdate", update);
        ctx.setVariable("fields", rows);
        ctx.setVariable("fieldCount", rows.size());
        ctx.setVariable("year", Year.now().getValue());
        return ctx;
    }

    private List<Map<String, Object>> buildRows(String schemaJson, Map<String, Object> data) {
        List<Map<String, Object>> fields = FormSchemaParser.extractActionFields(schemaJson, objectMapper);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> field : fields) {
            String id = str(field.get("id"));
            if (id.isBlank()) continue;
            Object raw = FieldValueResolver.resolve(data, id, objectMapper);
            String value = formatValue(field, raw);
            if (value.isBlank()) continue;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("label", firstNonBlank(str(field.get("label")), id));
            row.put("value", value);
            row.put("type", str(field.get("type")));
            row.put("step", str(field.get("_step")));
            rows.add(row);
        }
        return rows;
    }

    private String formatValue(Map<String, Object> field, Object value) {
        if (value == null) return "";
        if (value instanceof Boolean bool) return bool ? "Yes" : "No";
        if (value instanceof Map<?, ?> map) {
            String from = str(map.get("from"));
            String to = str(map.get("to"));
            if (!from.isBlank() || !to.isBlank()) {
                if (from.isBlank()) return truncate(to);
                if (to.isBlank()) return truncate(from);
                return truncate(from + " to " + to);
            }
            return truncate(scalar(map));
        }
        if (value instanceof Collection<?> collection) {
            if (collection.isEmpty()) return "";
            String type = str(field.get("type"));
            if ("array_form".equals(type)) {
                List<String> parts = new ArrayList<>();
                for (Object row : collection) {
                    String part = scalar(row);
                    if (!part.isBlank()) parts.add(part);
                }
                return truncate(String.join(" | ", parts));
            }
            return truncate(collection.stream()
                    .map(this::scalar)
                    .filter(s -> !s.isBlank())
                    .collect(Collectors.joining(", ")));
        }
        String text = value.toString().trim();
        if (text.startsWith("[") || text.startsWith("{")) {
            try {
                return formatValue(field, objectMapper.readValue(text, Object.class));
            } catch (Exception ignored) {
                return truncate(text);
            }
        }
        return truncate(text);
    }

    private String scalar(Object value) {
        if (value == null) return "";
        if (value instanceof Map<?, ?> map) {
            return map.values().stream()
                    .map(this::scalar)
                    .filter(s -> !s.isBlank())
                    .collect(Collectors.joining(" / "));
        }
        if (value instanceof Collection<?> collection) {
            return collection.stream().map(this::scalar).filter(s -> !s.isBlank()).collect(Collectors.joining(", "));
        }
        return value.toString().trim();
    }

    private Map<String, Object> sampleData(List<Map<String, Object>> fields) {
        Map<String, Object> data = new LinkedHashMap<>();
        for (Map<String, Object> field : fields) {
            String id = str(field.get("id"));
            if (id.isBlank()) continue;
            String type = str(field.get("type"));
            Object value = switch (type) {
                case "email" -> "sample@example.com";
                case "phone" -> "+1 555 0100";
                case "number" -> 42;
                case "date" -> LocalDate.now().toString();
                case "checkbox" -> true;
                case "dropdown", "radio", "select" -> firstOption(field);
                default -> "Sample " + firstNonBlank(str(field.get("label")), id);
            };
            data.put(id, value);
        }
        return data;
    }

    private Object firstOption(Map<String, Object> field) {
        Object options = field.get("options");
        if (options instanceof List<?> list && !list.isEmpty()) {
            Object first = list.get(0);
            if (first instanceof Map<?, ?> map) {
                Object label = map.get("label");
                return label != null ? label : map.get("value");
            }
            return first;
        }
        return "Sample option";
    }

    private void sendHtml(String from, String to, String subject, String html) {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, false, "UTF-8");
            helper.setFrom(from, fromName);
            helper.setReplyTo(from, fromName);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(html, true);
            mailSender.send(message);
            log.info("Submission email sent to {}", to);
        } catch (Exception e) {
            log.error("Failed to send submission email to {}: {}", to, e.getMessage());
            throw new RuntimeException("Failed to send submission email to " + to, e);
        }
    }

    private void addIfEmail(Set<String> recipients, String value) {
        if (value == null) return;
        String email = value.trim();
        if (EMAIL.matcher(email).matches()) recipients.add(email);
    }

    private void addConditionalRecipients(Set<String> recipients, Map<String, Object> effective, Map<String, Object> data) {
        Object rulesObj = effective.get("conditionalRecipients");
        if (!(rulesObj instanceof Collection<?> rules)) return;
        for (Object ruleObj : rules) {
            Map<String, Object> rule = asMap(ruleObj);
            if (rule == null) continue;
            Map<String, Object> condition = asMap(rule.get("condition"));
            if (condition == null || !matchesCondition(condition, data)) continue;
            Object fixed = rule.get("fixedRecipients");
            if (fixed instanceof Collection<?> values) {
                for (Object value : values) addIfEmail(recipients, str(value));
            }
            Object fieldIds = rule.get("recipientFieldIds");
            if (fieldIds instanceof Collection<?> values) {
                for (Object value : values) {
                    String fieldId = str(value).trim();
                    if (fieldId.isBlank()) continue;
                    String email = EmailResolver.resolvePersonEmail(data, fieldId, null, objectMapper);
                    addIfEmail(recipients, email);
                }
            }
        }
    }

    private boolean matchesCondition(Map<String, Object> condition, Map<String, Object> data) {
        String fieldId = str(condition.get("fieldId")).trim();
        if (fieldId.isBlank()) return false;
        Object raw = FieldValueResolver.resolve(data, fieldId, objectMapper);
        List<String> actual = toValueList(raw);
        List<String> expected = toValueList(condition.get("value"));
        String operator = str(condition.get("operator")).trim();
        if (operator.isBlank()) operator = "equals";
        return switch (operator) {
            case "not_equals" -> expected.isEmpty() ? !actual.isEmpty() : actual.stream().noneMatch(expected::contains);
            case "contains" -> !expected.isEmpty() && actual.stream().anyMatch(a -> expected.stream().anyMatch(a::contains));
            case "not_contains" -> expected.isEmpty() ? actual.isEmpty() : actual.stream().noneMatch(a -> expected.stream().anyMatch(a::contains));
            case "is_empty" -> actual.isEmpty();
            case "is_not_empty" -> !actual.isEmpty();
            default -> !expected.isEmpty() && actual.stream().anyMatch(expected::contains);
        };
    }

    private List<String> toValueList(Object value) {
        if (value == null) return List.of();
        if (value instanceof Collection<?> values) {
            List<String> out = new ArrayList<>();
            for (Object item : values) {
                String s = str(item).trim();
                if (!s.isEmpty()) out.add(s);
            }
            return out;
        }
        if (value instanceof Object[] values) {
            List<String> out = new ArrayList<>();
            for (Object item : values) {
                String s = str(item).trim();
                if (!s.isEmpty()) out.add(s);
            }
            return out;
        }
        String text = str(value).trim();
        if (text.isEmpty()) return List.of();
        if (text.startsWith("[") && text.endsWith("]")) {
            try {
                List<Object> parsed = objectMapper.readValue(text, new TypeReference<List<Object>>() {});
                return toValueList(parsed);
            } catch (Exception ignored) {
            }
        }
        if (text.contains(",")) {
            List<String> out = new ArrayList<>();
            for (String part : text.split(",")) {
                String s = part.trim();
                if (!s.isEmpty()) out.add(s);
            }
            if (!out.isEmpty()) return out;
        }
        return List.of(text);
    }

    private Map<String, Object> effectiveConfig(Map<String, Object> config, String templateId) {
        if (templateId == null || config == null) return config != null ? config : Map.of();
        Map<String, Object> byTemplate = asMap(config.get("byTemplate"));
        Map<String, Object> override = byTemplate != null ? asMap(byTemplate.get(templateId)) : null;
        if (override == null) return config;
        Map<String, Object> merged = new LinkedHashMap<>(config);
        if (override.containsKey("sendToSubmitter")) merged.put("sendToSubmitter", override.get("sendToSubmitter"));
        if (override.containsKey("recipientFieldIds")) merged.put("recipientFieldIds", override.get("recipientFieldIds"));
        if (override.containsKey("recipientFieldId")) merged.put("recipientFieldId", override.get("recipientFieldId"));
        if (override.containsKey("fixedRecipients")) merged.put("fixedRecipients", override.get("fixedRecipients"));
        if (override.containsKey("conditionalRecipients")) merged.put("conditionalRecipients", override.get("conditionalRecipients"));
        return merged;
    }

    private List<String> resolveRecipientFieldIds(Map<String, Object> config, Map<String, Object> schema) {
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        Object configured = config.get("recipientFieldIds");
        if (configured instanceof Collection<?> values) {
            for (Object value : values) {
                String id = str(value).trim();
                if (!id.isBlank()) ids.add(id);
            }
        }
        if (ids.isEmpty()) {
            String legacy = firstNonBlank(str(config.get("recipientFieldId")), str(schema.get("submittedByFieldId")));
            if (legacy != null && !legacy.isBlank()) ids.add(legacy.trim());
        }
        return new ArrayList<>(ids);
    }

    private boolean asBoolean(Object value, boolean fallback) {
        if (value instanceof Boolean bool) return bool;
        if (value instanceof String text) {
            if ("true".equalsIgnoreCase(text)) return true;
            if ("false".equalsIgnoreCase(text)) return false;
        }
        return fallback;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
    }

    private Map<String, Object> parseObject(String json) {
        if (json == null || json.isBlank()) return new LinkedHashMap<>();
        try {
            return objectMapper.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception first) {
            try {
                String inner = objectMapper.readValue(json, String.class);
                return objectMapper.readValue(inner, new TypeReference<LinkedHashMap<String, Object>>() {});
            } catch (Exception second) {
                log.warn("Failed to parse JSON payload: {}", second.getMessage());
                return new LinkedHashMap<>();
            }
        }
    }

    private static String str(Object value) {
        return value != null ? value.toString() : "";
    }

    private static String nullTo(String value, String fallback) {
        return value != null && !value.isBlank() ? value : fallback;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) return value.trim();
        }
        return null;
    }

    private static String truncate(String value) {
        if (value == null) return "";
        String trimmed = value.trim();
        return trimmed.length() <= MAX_VALUE_LENGTH ? trimmed : trimmed.substring(0, MAX_VALUE_LENGTH) + "â€¦";
    }
}






