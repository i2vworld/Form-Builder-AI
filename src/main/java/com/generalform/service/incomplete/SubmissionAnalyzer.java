package com.generalform.service.incomplete;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.util.*;

/**
 * Condition-aware, {@code array_form}-aware analyzer.
 * <p>
 * Mirrors frontend logic in {@code SubmissionsAnalytics.jsx:1292-1354} and
 * {@code FormRenderer.jsx:480-558} but as single source of truth on backend:
 * <ul>
 *   <li>condition operators: equals, not_equals, contains, not_contains, starts_with, ends_with,
 *       greater_than, less_than, greater_than_or_equal, less_than_or_equal, is_empty, is_not_empty</li>
 *   <li>supports {@code __today__} placeholder</li>
 *   <li>array_form children: checked across all rows; ANY row filled → considered filled</li>
 *   <li>parent array empty → children skipped (section inactive)</li>
 *   <li>numeric-aware comparisons (frontend {@code compareValues} parity)</li>
 *   <li>deep condition resolution via {@link FieldValueResolver} (handles group/array nesting + double-encoded JSON)</li>
 * </ul>
 */
public final class SubmissionAnalyzer {

    public record Analysis(int totalChecked, int filled, List<Map<String, Object>> missing) {}

    private SubmissionAnalyzer() {}

    @SuppressWarnings("unchecked")
    public static Analysis analyzeSingle(Map<String, Object> data,
                                         List<Map<String, Object>> actionFields,
                                         ObjectMapper om) {
        List<Map<String, Object>> missing = new ArrayList<>();
        int filled = 0, totalChecked = 0;

        Map<String, String> fieldToArrayParent = buildArrayParentIndex(actionFields);

        for (Map<String, Object> field : actionFields) {
            String fid = (String) field.get("id");
            if (fid == null) continue;

            Map<String, Object> cond = (Map<String, Object>) field.get("_condition");
            if (cond != null && !fid.equals(cond.get("fieldId")) && !conditionMet(cond, data, om)) continue;
            Map<String, Object> parentCond = (Map<String, Object>) field.get("_parentCondition");
            if (parentCond != null && !fid.equals(parentCond.get("fieldId")) && !conditionMet(parentCond, data, om)) continue;

            String parentArrayId = fieldToArrayParent.get(fid);
            if (parentArrayId == null) {
                String parentLabel = (String) field.get("_parent");
                if (parentLabel != null) parentArrayId = findArrayIdByLabel(actionFields, parentLabel);
            }
            boolean isArrayChild = parentArrayId != null;

            if (isArrayChild) {
                Object parentVal = FieldValueResolver.resolve(data, parentArrayId, om);
                if (parentVal == null) parentVal = data.get(parentArrayId);
                if (isEmpty(parentVal)) continue;

                List<Object> rows = parseArrayValue(parentVal, om);
                if (rows == null) {
                    // not a parsable array — treat as inactive (backend parity with frontend: `!isEmpty` guard)
                    continue;
                }
                if (rows.isEmpty()) continue; // empty array → section inactive, skip child

                boolean anyFilled = false;
                for (Object rowObj : rows) {
                    if (rowObj instanceof Map) {
                        Map<String, Object> row = (Map<String, Object>) rowObj;
                        Object direct = row.get(fid);
                        if (!isEmpty(direct)) { anyFilled = true; break; }
                        // group inside array: row = { groupId: { childId: val } } OR flat fallback row[childId]
                        for (Object rv : row.values()) {
                            if (rv instanceof Map && !isEmpty(((Map<String, Object>) rv).get(fid))) { anyFilled = true; break; }
                        }
                        if (anyFilled) break;
                        // deep search inside row via resolver (handles double-encoded child)
                        Object deep = FieldValueResolver.resolve(row, fid, om);
                        if (!isEmpty(deep)) { anyFilled = true; break; }
                    }
                }
                if (anyFilled) filled++;
                else missing.add(field);
                totalChecked++;
                continue;
            }

            totalChecked++;
            Object val = FieldValueResolver.resolve(data, fid, om);
            if (val == null) val = data.get(fid);
            if (isEmpty(val)) missing.add(field);
            else filled++;
        }
        return new Analysis(totalChecked, filled, missing);
    }

    private static List<Object> parseArrayValue(Object parentVal, ObjectMapper om) {
        if (parentVal == null) return null;
        if (parentVal instanceof List) {
            @SuppressWarnings("unchecked") List<Object> l = (List<Object>) parentVal; return l;
        }
        String s = parentVal.toString().trim();
        if (s.isEmpty()) return null;
        // handle double-encoded: "\"[{...}]\""
        String t = s;
        if ((t.startsWith("\"") && t.endsWith("\""))) {
            try { t = om.readValue(t, String.class); } catch (Exception ignored) {}
        }
        t = t.trim();
        if (!t.startsWith("[")) return null;
        try {
            List<Object> rows = om.readValue(t, new TypeReference<List<Object>>() {});
            return rows;
        } catch (Exception e) {
            // try once more after unescaping
            try {
                String unescaped = t.replace("\\\"", "\"");
                return om.readValue(unescaped, new TypeReference<List<Object>>() {});
            } catch (Exception ignored) { return null; }
        }
    }

    private static Map<String, String> buildArrayParentIndex(List<Map<String, Object>> actionFields) {
        Map<String, String> index = new HashMap<>();
        for (Map<String, Object> af : actionFields) {
            if ("array_form".equals(af.get("type"))) {
                String arrayId = (String) af.get("id");
                @SuppressWarnings("unchecked") List<Map<String, Object>> children = (List<Map<String, Object>>) af.get("fields");
                if (children != null && arrayId != null) {
                    for (Map<String, Object> c : children) {
                        String cid = (String) c.get("id");
                        if (cid != null) index.put(cid, arrayId);
                        // group inside array: also index grandchildren
                        if ("group".equals(c.get("type")) && c.get("fields") instanceof List) {
                            for (Object gc : (List<?>) c.get("fields")) {
                                if (gc instanceof Map) {
                                    String gcid = (String) ((Map<?,?>) gc).get("id");
                                    if (gcid != null) index.put(gcid, arrayId);
                                }
                            }
                        }
                    }
                }
            }
        }
        return index;
    }

    private static String findArrayIdByLabel(List<Map<String, Object>> actionFields, String label) {
        for (Map<String, Object> af : actionFields) {
            if ("array_form".equals(af.get("type")) && label.equals(af.get("label"))) return (String) af.get("id");
        }
        return null;
    }

    private static boolean conditionMet(Map<String, Object> cond, Map<String, Object> data, ObjectMapper om) {
        String fid = (String) cond.get("fieldId");
        String op = (String) cond.get("operator");
        String exp = (String) cond.get("value");

        Object actualRaw = FieldValueResolver.resolve(data, fid, om);
        if (actualRaw == null) actualRaw = data.get(fid);
        String actualStr = actualRaw != null ? actualRaw.toString().trim() : "";

        if ("__today__".equals(exp)) exp = LocalDate.now().toString();
        if (exp == null) exp = "";
        if (op == null) return true;
        exp = exp.trim();

        // numeric-aware compare parity with frontend compareValues
        return switch (op) {
            case "equals" -> exp.equals(actualStr);
            case "not_equals" -> !exp.equals(actualStr);
            case "contains" -> actualStr.contains(exp);
            case "not_contains" -> !actualStr.contains(exp);
            case "starts_with" -> actualStr.startsWith(exp);
            case "ends_with" -> actualStr.endsWith(exp);
            case "greater_than" -> compare(actualStr, exp) > 0;
            case "less_than" -> compare(actualStr, exp) < 0;
            case "greater_than_or_equal" -> compare(actualStr, exp) >= 0;
            case "less_than_or_equal" -> compare(actualStr, exp) <= 0;
            case "is_empty" -> actualStr.isEmpty();
            case "is_not_empty" -> !actualStr.isEmpty();
            default -> true;
        };
    }

    private static int compare(String a, String b) {
        // try numeric first (frontend parity), fallback lexicographic
        try {
            double da = Double.parseDouble(a);
            double db = Double.parseDouble(b);
            return Double.compare(da, db);
        } catch (NumberFormatException ignored) {}
        // try date (yyyy-MM-dd lexicographic equals chronological)
        return a.compareTo(b);
    }

    private static boolean isEmpty(Object v) {
        if (v == null) return true;
        if (v instanceof String s) {
            String t = s.trim();
            return t.isEmpty() || t.equalsIgnoreCase("null") || t.equalsIgnoreCase("undefined")
                    || t.equals("[]") || t.equals("{}");
        }
        if (v instanceof Collection<?> c) return c.isEmpty();
        if (v instanceof Map<?,?> m) return m.isEmpty();
        return false;
    }
}
