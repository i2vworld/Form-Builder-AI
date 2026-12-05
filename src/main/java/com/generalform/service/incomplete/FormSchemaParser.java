package com.generalform.service.incomplete;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Parses the dynamic form schema JSON and extracts actionable fields.
 * <p>
 * Schema shape (steps OR flat fields):
 * <pre>
 * { steps: [ { title, fields: [...] }, ... ] }
 * { fields: [...] }
 * </pre>
 * Groups ({@code group}/{@code array_form}) are unwrapped recursively while
 * preserving {@code _step}, {@code _parent}, {@code _condition} metadata
 * used by {@link SubmissionAnalyzer}.
 */
@Slf4j
public final class FormSchemaParser {

    private FormSchemaParser() {}

    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> extractActionFields(String schemaJson, ObjectMapper om) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (schemaJson == null || schemaJson.isBlank()) return result;

        try {
            Map<String, Object> schema = om.readValue(schemaJson,
                    new TypeReference<LinkedHashMap<String, Object>>() {});

            List<Map<String, Object>> steps = (List<Map<String, Object>>) schema.get("steps");
            if (steps != null) {
                for (Map<String, Object> step : steps) {
                    Object title = step.get("title") != null ? step.get("title") : step.get("id");
                    String stepTitle = title != null ? title.toString() : null;
                    List<Map<String, Object>> fields = (List<Map<String, Object>>) step.get("fields");
                    if (fields != null) {
                        collectActionFields(fields, result, stepTitle, null, null);
                    }
                }
            } else {
                List<Map<String, Object>> fields = (List<Map<String, Object>>) schema.get("fields");
                if (fields != null) {
                    collectActionFields(fields, result, null, null, null);
                }
            }
        } catch (Exception e) {
            log.warn("Failed to parse schema", e);
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private static void collectActionFields(List<Map<String, Object>> fields,
                                            List<Map<String, Object>> out,
                                            String stepTitle,
                                            String parentLabel,
                                            Map<String, Object> parentCondition) {
        if (fields == null) return;

        for (Map<String, Object> field : fields) {
            String type = (String) field.get("type");
            Map<String, Object> thisCondition = (Map<String, Object>) field.get("condition");

            if ("group".equals(type) || "array_form".equals(type)) {
                Map<String, Object> effective = thisCondition != null ? thisCondition : parentCondition;
                collectActionFields(
                        (List<Map<String, Object>>) field.get("fields"),
                        out, stepTitle, (String) field.get("label"), effective);
            } else if (!"label".equals(type)) {
                Map<String, Object> enriched = new LinkedHashMap<>(field);
                if (stepTitle != null) enriched.put("_step", stepTitle);
                if (parentLabel != null) enriched.put("_parent", parentLabel);
                if (thisCondition != null) enriched.put("_condition", thisCondition);
                if (parentCondition != null) enriched.put("_parentCondition", parentCondition);
                out.add(enriched);
            }
        }
    }

    public static String findFieldId(List<Map<String, Object>> fields,
                                     Predicate<Map<String, Object>> matcher) {
        return fields.stream()
                .filter(matcher)
                .map(f -> f.get("id") != null ? f.get("id").toString() : "")
                .findFirst()
                .orElse(null);
    }
}
