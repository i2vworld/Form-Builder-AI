package com.generalform.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.generalform.dto.AnalyticsAskRequest;
import com.generalform.dto.AnalyticsAskResponse;
import com.generalform.entity.FormSubmission;
import com.generalform.entity.FormTemplate;
import com.generalform.repository.FormSubmissionRepository;
import com.generalform.repository.FormTemplateRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class FormAnalyticsAssistantService {

    private static final Set<String> CHOICE_TYPES = Set.of("dropdown", "radio", "checkbox", "multi_select");
    private static final Set<String> CONTAINER_TYPES = Set.of("group", "array_form");
    private static final int MAX_DATASETS = 40;
    private static final int MAX_CHART_POINTS = 12;
    private static final Pattern SENSITIVE_FIELD = Pattern.compile(
            "\\b(name|e-?mail|phone|mobile|address|aadhaar|aadhar|pan|passport|bank|account|salary|wage|" +
            "compensation|ssn|tax.?id|employee.?id|customer.?id|policy.?number|insurance.?number|" +
            "date.?of.?birth|birth.?date|birth(day)?|\\bdob\\b|diagnosis|medical|health.?record)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern EMAIL_VALUE = Pattern.compile("[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}", Pattern.CASE_INSENSITIVE);
    private static final Pattern PHONE_VALUE = Pattern.compile("\\+?\\d[\\d\\s().-]{7,}\\d");

    private final ObjectMapper objectMapper;
    private final FormTemplateRepository templateRepository;
    private final FormSubmissionRepository submissionRepository;
    private final AzureOpenAiAnalyticsClient aiClient;

    public AnalyticsAskResponse ask(java.util.UUID formId, AnalyticsAskRequest request) {
        FormTemplate template = templateRepository.findById(formId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Form not found."));
        List<SchemaField> fields = parseFields(template.getSchemaJson());
        Map<String, SchemaField> fieldsById = fields.stream()
                .collect(Collectors.toMap(SchemaField::id, field -> field, (first, ignored) -> first, LinkedHashMap::new));
        AnalyticsAskRequest.Filters filters = request.filters();
        LocalDate from = parseDate(filters == null ? null : filters.dateFrom(), "dateFrom");
        LocalDate to = parseDate(filters == null ? null : filters.dateTo(), "dateTo");
        if (from != null && to != null && from.isAfter(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "dateFrom must be on or before dateTo.");
        }

        String emptyFieldId = clean(filters == null ? null : filters.emptyFieldId());
        String valueFieldId = clean(filters == null ? null : filters.valueFieldId());
        String valueMatch = clean(filters == null ? null : filters.valueMatch());
        validateFilters(emptyFieldId, valueFieldId, fieldsById);

        List<ParsedSubmission> matching = new ArrayList<>();
        for (FormSubmission submission : submissionRepository.findByFormTemplateIdOrderBySubmittedAtDesc(formId)) {
            JsonNode data = parseSubmissionData(submission.getSubmissionData());
            if (!matchesDate(submission.getSubmittedAt(), from, to)) continue;
            if (!matchesEmptyFilter(data, emptyFieldId, fields, fieldsById)) continue;
            if (!matchesValueFilter(data, valueFieldId, valueMatch, fieldsById)) continue;
            matching.add(new ParsedSubmission(submission, data));
        }

        if (matching.isEmpty()) {
            return new AnalyticsAskResponse("No submissions match the current filters.", 0, List.of(), null);
        }

        LinkedHashMap<String, Dataset> datasets = buildDatasets(matching, fields, fieldsById);
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("analyzedCount", matching.size());
        context.put("datasets", datasets.values().stream().map(Dataset::toPromptMap).toList());

        String safeQuestion = redactIdentifiers(request.question().trim());
        AzureOpenAiAnalyticsClient.ModelAnswer modelAnswer = aiClient.answer(safeQuestion, context);
        Dataset selectedDataset = modelAnswer.datasetId() == null ? null : datasets.get(modelAnswer.datasetId());
        AnalyticsAskResponse.Chart chart = selectedDataset == null ? null : new AnalyticsAskResponse.Chart(
                selectedDataset.title(), selectedDataset.metricLabel(), selectedDataset.data());
        List<AnalyticsAskResponse.Highlight> highlights = selectedDataset == null
                ? List.of()
                : selectedDataset.data().stream()
                    .sorted(Comparator.comparingDouble(AnalyticsAskResponse.Point::value).reversed())
                    .limit(3)
                    .map(point -> new AnalyticsAskResponse.Highlight(
                            point.label(), formatMetric(point.value(), selectedDataset.metricLabel())))
                    .toList();

        return new AnalyticsAskResponse(modelAnswer.answer(), matching.size(), highlights, chart);
    }

    private void validateFilters(String emptyFieldId, String valueFieldId, Map<String, SchemaField> fields) {
        if (StringUtils.hasText(emptyFieldId)
                && !"_any".equals(emptyFieldId)
                && !"_all_filled".equals(emptyFieldId)
                && !fields.containsKey(emptyFieldId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The completeness filter references an unknown field.");
        }
        if (StringUtils.hasText(valueFieldId)) {
            SchemaField field = fields.get(valueFieldId);
            if (field == null || !CHOICE_TYPES.contains(field.type())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The answer filter must reference a choice field.");
            }
        }
    }

    private boolean matchesDate(LocalDateTime submittedAt, LocalDate from, LocalDate to) {
        if (from == null && to == null) return true;
        if (submittedAt == null) return false;
        LocalDate date = submittedAt.toLocalDate();
        return (from == null || !date.isBefore(from)) && (to == null || !date.isAfter(to));
    }

    private boolean matchesEmptyFilter(
            JsonNode data,
            String emptyFieldId,
            List<SchemaField> fields,
            Map<String, SchemaField> fieldsById) {
        if (!StringUtils.hasText(emptyFieldId)) return true;
        if ("_any".equals(emptyFieldId)) {
            return fields.stream().filter(this::isActionable)
                    .filter(field -> isApplicable(data, field, fieldsById))
                    .anyMatch(field -> isFieldEmpty(data, field));
        }
        if ("_all_filled".equals(emptyFieldId)) {
            return fields.stream().filter(this::isActionable)
                    .filter(field -> isApplicable(data, field, fieldsById))
                    .noneMatch(field -> isFieldEmpty(data, field));
        }
        SchemaField field = fieldsById.get(emptyFieldId);
        return !isApplicable(data, field, fieldsById) || isFieldEmpty(data, field);
    }

    private boolean matchesValueFilter(JsonNode data, String fieldId, String valueMatch, Map<String, SchemaField> fields) {
        if (!StringUtils.hasText(fieldId)) return true;
        SchemaField field = fields.get(fieldId);
        List<String> values = collectScalarValues(findFieldValues(data, fieldId), field.type());
        if (values.isEmpty()) return false;
        if (!StringUtils.hasText(valueMatch)) return true;
        return values.stream().anyMatch(value -> value.equals(valueMatch));
    }

    private boolean isApplicable(JsonNode data, SchemaField field, Map<String, SchemaField> fieldsById) {
        if (field == null) return false;
        if (!"array_form".equals(field.parentType())) return true;
        SchemaField parent = fieldsById.get(field.parentId());
        return parent != null && findFieldValues(data, parent.id()).stream().anyMatch(value -> !isEmptyValue(value));
    }

    private boolean isActionable(SchemaField field) {
        return !CONTAINER_TYPES.contains(field.type()) && !"label".equals(field.type());
    }

    private boolean isFieldEmpty(JsonNode data, SchemaField field) {
        return findFieldValues(data, field.id()).stream().noneMatch(value -> !isEmptyValue(value));
    }

    private List<SchemaField> parseFields(String schemaJson) {
        if (!StringUtils.hasText(schemaJson)) return List.of();
        try {
            JsonNode root = objectMapper.readTree(schemaJson);
            List<SchemaField> fields = new ArrayList<>();
            JsonNode steps = root.path("steps");
            if (steps.isArray()) {
                for (JsonNode step : steps) collectSchemaFields(step.path("fields"), null, null, fields);
            } else {
                collectSchemaFields(root.path("fields"), null, null, fields);
            }
            return fields;
        } catch (Exception exception) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "The form schema could not be read.");
        }
    }

    private void collectSchemaFields(JsonNode fields, String parentId, String parentType, List<SchemaField> output) {
        if (!fields.isArray()) return;
        for (JsonNode field : fields) {
            String id = field.path("id").asText("").trim();
            String label = field.path("label").asText(id).trim();
            String type = field.path("type").asText("").trim().toLowerCase(Locale.ROOT);
            if (StringUtils.hasText(id) && !"label".equals(type)) {
                output.add(new SchemaField(id, limit(label, 100), type, parentId, parentType, readOptions(field.path("options"))));
            }
            if (CONTAINER_TYPES.contains(type)) {
                collectSchemaFields(field.path("fields"), id, type, output);
            }
        }
    }

    private Map<String, String> readOptions(JsonNode options) {
        Map<String, String> values = new LinkedHashMap<>();
        if (!options.isArray()) return values;
        for (JsonNode option : options) {
            String value;
            if (option.isTextual() || option.isNumber()) {
                value = option.asText();
            } else {
                value = option.path("label").asText(option.path("value").asText(""));
            }
            value = limit(value.trim(), 100);
            if (StringUtils.hasText(value) && !containsIdentifier(value)) {
                values.put(value.toLowerCase(Locale.ROOT), value);
            }
        }
        return values;
    }

    private JsonNode parseSubmissionData(String raw) {
        if (!StringUtils.hasText(raw)) return objectMapper.createObjectNode();
        try {
            JsonNode data = objectMapper.readTree(raw);
            return data == null ? objectMapper.createObjectNode() : data;
        } catch (Exception ignored) {
            return objectMapper.createObjectNode();
        }
    }

    private List<JsonNode> findFieldValues(JsonNode root, String fieldId) {
        List<JsonNode> values = new ArrayList<>();
        collectFieldValues(root, fieldId, values);
        return values;
    }

    private void collectFieldValues(JsonNode node, String fieldId, List<JsonNode> values) {
        if (node == null || node.isNull()) return;
        JsonNode normalized = unwrapJsonText(node);
        if (normalized != node) {
            collectFieldValues(normalized, fieldId, values);
            return;
        }
        if (node.isObject()) {
            if (node.has(fieldId)) {
                values.add(unwrapJsonText(node.get(fieldId)));
                return;
            }
            node.elements().forEachRemaining(child -> collectFieldValues(child, fieldId, values));
        } else if (node.isArray()) {
            node.elements().forEachRemaining(child -> collectFieldValues(child, fieldId, values));
        }
    }

    private JsonNode unwrapJsonText(JsonNode node) {
        if (!node.isTextual()) return node;
        String text = node.asText().trim();
        if (!(text.startsWith("[") && text.endsWith("]")) && !(text.startsWith("{") && text.endsWith("}"))) {
            return node;
        }
        try {
            return objectMapper.readTree(text);
        } catch (Exception ignored) {
            return node;
        }
    }

    private boolean isEmptyValue(JsonNode original) {
        if (original == null || original.isNull() || original.isMissingNode()) return true;
        JsonNode value = unwrapJsonText(original);
        if (value != original) return isEmptyValue(value);
        if (value.isTextual()) {
            String text = value.asText().trim();
            return text.isEmpty() || "null".equalsIgnoreCase(text) || "undefined".equalsIgnoreCase(text);
        }
        if (value.isArray()) return value.isEmpty();
        if (value.isObject()) return value.isEmpty();
        return false;
    }

    private List<String> collectScalarValues(List<JsonNode> nodes, String fieldType) {
        List<String> values = new ArrayList<>();
        for (JsonNode node : nodes) collectScalarValues(node, fieldType, values);
        return values;
    }

    private void collectScalarValues(JsonNode original, String fieldType, List<String> output) {
        if (original == null || original.isNull()) return;
        JsonNode node = unwrapJsonText(original);
        if (node != original) {
            collectScalarValues(node, fieldType, output);
        } else if (node.isArray()) {
            node.elements().forEachRemaining(child -> collectScalarValues(child, fieldType, output));
        } else if (node.isObject()) {
            JsonNode display = node.has("label") ? node.get("label")
                    : node.has("name") ? node.get("name")
                    : node.has("value") ? node.get("value")
                    : node.has("id") ? node.get("id") : null;
            if (display != null && display.isValueNode()) {
                collectScalarValues(display, fieldType, output);
            }
        } else if (node.isValueNode()) {
            String text = node.asText("").trim();
            if (!StringUtils.hasText(text)) return;
            if (Set.of("checkbox", "multi_select").contains(fieldType) && text.contains(",")) {
                for (String part : text.split(",")) if (StringUtils.hasText(part.trim())) output.add(part.trim());
            } else {
                output.add(text);
            }
        }
    }

    private LinkedHashMap<String, Dataset> buildDatasets(List<ParsedSubmission> submissions, List<SchemaField> fields, Map<String, SchemaField> fieldsById) {
        LinkedHashMap<String, Dataset> datasets = new LinkedHashMap<>();
        TreeMap<String, Integer> dates = new TreeMap<>();
        for (ParsedSubmission parsed : submissions) {
            LocalDateTime submittedAt = parsed.submission().getSubmittedAt();
            if (submittedAt != null) dates.merge(submittedAt.toLocalDate().toString(), 1, Integer::sum);
        }
        if (!dates.isEmpty()) {
            List<AnalyticsAskResponse.Point> trend = dates.entrySet().stream()
                    .skip(Math.max(0, dates.size() - 30L))
                    .map(entry -> new AnalyticsAskResponse.Point(entry.getKey(), entry.getValue()))
                    .toList();
            addDataset(datasets, new Dataset("submissions_over_time", "Submissions over time", "Submissions", trend, Map.of()));

            List<AnalyticsAskResponse.Point> peaks = dates.entrySet().stream()
                    .sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                    .limit(MAX_CHART_POINTS)
                    .map(entry -> new AnalyticsAskResponse.Point(entry.getKey(), entry.getValue()))
                    .toList();
            addDataset(datasets, new Dataset("top_submission_dates", "Top submission dates", "Submissions", peaks, Map.of()));
        }

        List<FieldCompletion> completion = new ArrayList<>();
        for (SchemaField field : fields) {
            if (!isActionable(field) || isSensitiveField(field)) continue;
            int filled = 0;
            int empty = 0;
            for (ParsedSubmission parsed : submissions) {
                if (!isApplicable(parsed.data(), field, fieldsById)) continue;
                if (isFieldEmpty(parsed.data(), field)) empty++;
                else filled++;
            }
            int total = filled + empty;
            if (total == 0) continue;
            double rate = Math.round((filled * 1000.0 / total)) / 10.0;
            completion.add(new FieldCompletion(field.label(), filled, empty, total, rate));
        }
        if (!completion.isEmpty()) {
            List<AnalyticsAskResponse.Point> lowest = completion.stream()
                    .sorted(Comparator.comparingDouble(FieldCompletion::rate).thenComparing(FieldCompletion::label))
                    .limit(MAX_CHART_POINTS)
                    .map(item -> new AnalyticsAskResponse.Point(item.label(), item.rate()))
                    .toList();
            List<AnalyticsAskResponse.Point> highest = completion.stream()
                    .sorted(Comparator.comparingDouble(FieldCompletion::rate).reversed().thenComparing(FieldCompletion::label))
                    .limit(MAX_CHART_POINTS)
                    .map(item -> new AnalyticsAskResponse.Point(item.label(), item.rate()))
                    .toList();
            List<Map<String, Object>> details = completion.stream()
                    .sorted(Comparator.comparingDouble(FieldCompletion::rate))
                    .limit(30)
                    .map(item -> Map.<String, Object>of("field", item.label(), "filled", item.filled(), "empty", item.empty(), "completionPercent", item.rate()))
                    .toList();
            addDataset(datasets, new Dataset("field_completion_lowest", "Lowest field completion", "Completion (%)", lowest, Map.of("fieldCounts", details)));
            addDataset(datasets, new Dataset("field_completion_highest", "Highest field completion", "Completion (%)", highest, Map.of("fieldCounts", details)));
        }

        for (SchemaField field : fields) {
            if (datasets.size() >= MAX_DATASETS) break;
            if (isSensitiveField(field) || !isActionable(field)) continue;
            if (CHOICE_TYPES.contains(field.type()) && !field.options().isEmpty()) {
                Map<String, Integer> counts = new HashMap<>();
                for (ParsedSubmission parsed : submissions) {
                    for (String value : collectScalarValues(findFieldValues(parsed.data(), field.id()), field.type())) {
                        String key = field.options().get(value.toLowerCase(Locale.ROOT));
                        counts.merge(key == null ? "Other / unlisted" : key, 1, Integer::sum);
                    }
                }
                List<AnalyticsAskResponse.Point> points = counts.entrySet().stream()
                        .sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                        .limit(MAX_CHART_POINTS)
                        .map(entry -> new AnalyticsAskResponse.Point(entry.getKey(), entry.getValue()))
                        .toList();
                if (!points.isEmpty()) {
                    String key = "choice:" + field.id();
                    int total = counts.values().stream().mapToInt(Integer::intValue).sum();
                    addDataset(datasets, new Dataset(key, "Answers for " + field.label(), "Responses", points, Map.of("total", total)));
                }
            } else if ("date".equals(field.type())) {
                Map<String, Integer> counts = new HashMap<>();
                for (ParsedSubmission parsed : submissions) {
                    for (String value : collectScalarValues(findFieldValues(parsed.data(), field.id()), field.type())) {
                        String date = normalizeDateValue(value);
                        if (date != null) counts.merge(date, 1, Integer::sum);
                    }
                }
                List<AnalyticsAskResponse.Point> points = counts.entrySet().stream()
                        .sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                        .limit(MAX_CHART_POINTS)
                        .map(entry -> new AnalyticsAskResponse.Point(entry.getKey(), entry.getValue()))
                        .toList();
                if (!points.isEmpty()) {
                    addDataset(datasets, "date:" + field.id(), "Date answers for " + field.label(), "Responses", points, Map.of());
                }
            } else if (Set.of("number", "range").contains(field.type())) {
                List<Double> values = new ArrayList<>();
                for (ParsedSubmission parsed : submissions) {
                    for (String value : collectScalarValues(findFieldValues(parsed.data(), field.id()), field.type())) {
                        try { values.add(Double.parseDouble(value)); } catch (NumberFormatException ignored) { }
                    }
                }
                if (!values.isEmpty()) {
                    double min = values.stream().mapToDouble(Double::doubleValue).min().orElse(0);
                    double max = values.stream().mapToDouble(Double::doubleValue).max().orElse(0);
                    double average = values.stream().mapToDouble(Double::doubleValue).average().orElse(0);
                    List<AnalyticsAskResponse.Point> points = List.of(
                            new AnalyticsAskResponse.Point("Minimum", roundOne(min)),
                            new AnalyticsAskResponse.Point("Average", roundOne(average)),
                            new AnalyticsAskResponse.Point("Maximum", roundOne(max)));
                    addDataset(datasets, "numeric:" + field.id(), "Numeric summary for " + field.label(), "Value", points,
                            Map.of("count", values.size(), "minimum", roundOne(min), "average", roundOne(average), "maximum", roundOne(max)));
                }
            }
        }
        return datasets;
    }

    private void addDataset(Map<String, Dataset> datasets, Dataset dataset) {
        if (datasets.size() < MAX_DATASETS && dataset.data() != null && !dataset.data().isEmpty()) {
            datasets.putIfAbsent(dataset.id(), dataset);
        }
    }

    private void addDataset(Map<String, Dataset> datasets, String id, String title, String metric, List<AnalyticsAskResponse.Point> points, Map<String, Object> details) {
        addDataset(datasets, new Dataset(id, limit(title, 100), metric, points, details));
    }

    private boolean isSensitiveField(SchemaField field) {
        return "email".equals(field.type()) || SENSITIVE_FIELD.matcher(field.label() + " " + field.id()).find();
    }

    private boolean containsIdentifier(String value) {
        return EMAIL_VALUE.matcher(value).find() || PHONE_VALUE.matcher(value).matches();
    }

    private String redactIdentifiers(String question) {
        return PHONE_VALUE.matcher(EMAIL_VALUE.matcher(question).replaceAll("[redacted]"))
                .replaceAll("[redacted]");
    }

    private String normalizeDateValue(String value) {
        if (value == null || value.length() < 10) return null;
        try { return LocalDate.parse(value.substring(0, 10)).toString(); }
        catch (DateTimeParseException ignored) { return null; }
    }

    private LocalDate parseDate(String raw, String name) {
        String value = clean(raw);
        if (value == null) return null;
        try { return LocalDate.parse(value); }
        catch (DateTimeParseException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, name + " must be an ISO date.");
        }
    }

    private String clean(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private String limit(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max);
    }

    private double roundOne(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private String formatMetric(double value, String metricLabel) {
        if (metricLabel != null && metricLabel.contains("%")) return value + "%";
        if (value == Math.rint(value)) return Long.toString((long) value);
        return Double.toString(value);
    }

    private record SchemaField(
            String id,
            String label,
            String type,
            String parentId,
            String parentType,
            Map<String, String> options) {
    }

    private record ParsedSubmission(FormSubmission submission, JsonNode data) {
    }

    private record FieldCompletion(String label, int filled, int empty, int total, double rate) {
    }

    private record Dataset(
            String id,
            String title,
            String metricLabel,
            List<AnalyticsAskResponse.Point> data,
            Map<String, Object> details) {
        Map<String, Object> toPromptMap() {
            return Map.of(
                    "id", id,
                    "title", title,
                    "metricLabel", metricLabel,
                    "data", data,
                    "details", details);
        }
    }
}
