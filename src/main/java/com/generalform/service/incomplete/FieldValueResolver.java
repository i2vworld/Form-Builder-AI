package com.generalform.service.incomplete;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Centralized field-value resolution and deep email search.
 * <p>
 * Aligns with frontend {@code deepGet} / {@code findEmailDeep} in
 * {@code SubmissionsAnalytics.jsx:1226-1287} and {@code FormRenderer.jsx} isFieldVisible.
 * Handles: direct map, nested Map/List, JSON-encoded strings (single + double-encoded),
 * blobUrl strings (treated as plain values, not JSON), and cycle-safe traversal.
 */
public final class FieldValueResolver {

    private static final Pattern EMAIL_RE = Pattern.compile(
            "[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}");

    private FieldValueResolver() {}

    /** Deep resolve field value by id; returns {@code null} if not found. */
    public static Object resolve(Map<String, Object> data, String fieldId, ObjectMapper om) {
        if (data == null || fieldId == null) return null;
        if (data.containsKey(fieldId)) return data.get(fieldId);
        return resolveDeep(data, fieldId, om, new IdentityHashMap<>());
    }

    @SuppressWarnings("unchecked")
    private static Object resolveDeep(Object cur, String fieldId, ObjectMapper om, Map<Object, Boolean> seen) {
        if (cur == null || seen.containsKey(cur)) return null;
        if (cur instanceof Map<?, ?> m) {
            seen.put(cur, Boolean.TRUE);
            Map<String, Object> map = (Map<String, Object>) m;
            if (map.containsKey(fieldId)) return map.get(fieldId);
            for (Object v : map.values()) {
                Object r = resolveInValue(v, fieldId, om, seen);
                if (r != null) return r;
            }
        } else if (cur instanceof List<?> list) {
            seen.put(cur, Boolean.TRUE);
            for (Object it : list) {
                if (it instanceof Map<?, ?> mm) {
                    Map<String, Object> map = (Map<String, Object>) mm;
                    if (map.containsKey(fieldId)) return map.get(fieldId);
                    Object r = resolveDeep(map, fieldId, om, seen);
                    if (r != null) return r;
                }
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static Object resolveInValue(Object value, String fieldId, ObjectMapper om, Map<Object, Boolean> seen) {
        if (value instanceof Map<?, ?> m) {
            return resolveDeep(m, fieldId, om, seen);
        } else if (value instanceof List<?> list) {
            for (Object it : list) {
                if (it instanceof Map<?, ?> mm) {
                    Map<String, Object> map = (Map<String, Object>) mm;
                    if (map.containsKey(fieldId)) return map.get(fieldId);
                    Object r = resolveDeep(map, fieldId, om, seen);
                    if (r != null) return r;
                }
            }
        } else if (value instanceof String s) {
            String t = s.trim();
            // blob URLs are never JSON — short-circuit before parse attempt
            if (isBlobUrl(t)) return null;
            if (isJsonObject(t) || isJsonArray(t)) {
                Object parsed = tryParseJson(t, om);
                if (parsed != null) {
                    // handle double-encoded: stringified JSON inside stringified JSON
                    if (parsed instanceof String ps) {
                        String pt = ps.trim();
                        if (isJsonObject(pt) || isJsonArray(pt)) {
                            Object reparsed = tryParseJson(pt, om);
                            if (reparsed != null) parsed = reparsed;
                        }
                    }
                    if (parsed instanceof Map) {
                        Map<String, Object> map = (Map<String, Object>) parsed;
                        if (map.containsKey(fieldId)) return map.get(fieldId);
                        Object r = resolveDeep(map, fieldId, om, seen);
                        if (r != null) return r;
                    } else if (parsed instanceof List<?> arr) {
                        for (Object it : (List<?>) arr) {
                            if (it instanceof Map<?, ?> mm) {
                                Map<String, Object> map = (Map<String, Object>) mm;
                                if (map.containsKey(fieldId)) return map.get(fieldId);
                                Object r = resolveDeep(map, fieldId, om, seen);
                                if (r != null) return r;
                            } else if (it instanceof String is) {
                                // array of stringified objects
                                String itT = is.trim();
                                if (isJsonObject(itT)) {
                                    Object ip = tryParseJson(itT, om);
                                    if (ip instanceof Map<?, ?> im && ((Map<String,Object>)im).containsKey(fieldId))
                                        return ((Map<String,Object>)im).get(fieldId);
                                }
                            }
                        }
                    }
                }
            }
        }
        return null;
    }

    /** Deep search for any email-like string in an arbitrary object graph. Cycle-safe. */
    public static String findEmailDeep(Object obj, ObjectMapper om) {
        return findEmailDeep(obj, om, new IdentityHashMap<>());
    }

    @SuppressWarnings("unchecked")
    private static String findEmailDeep(Object obj, ObjectMapper om, Map<Object, Boolean> seen) {
        if (obj == null || seen.containsKey(obj)) return null;

        if (obj instanceof String s) {
            Matcher m = EMAIL_RE.matcher(s);
            if (m.find()) return m.group().trim();
            String t = s.trim();
            if (isBlobUrl(t)) return null; // blob URL itself is not an email, skip deep parse
            if (isJsonObject(t) || isJsonArray(t)) {
                Object parsed = tryParseJson(t, om);
                if (parsed != null) {
                    if (parsed instanceof String ps) {
                        String pt = ps.trim();
                        if (isJsonObject(pt) || isJsonArray(pt)) {
                            Object reparsed = tryParseJson(pt, om);
                            if (reparsed != null) parsed = reparsed;
                        }
                    }
                    String r = findEmailDeep(parsed, om, seen);
                    if (r != null) return r;
                }
            }
            return null;
        }

        seen.put(obj, Boolean.TRUE);

        if (obj instanceof Map<?, ?> map) {
            for (Object v : map.values()) {
                String r = findEmailDeep(v, om, seen);
                if (r != null) return r;
            }
        } else if (obj instanceof List<?> list) {
            for (Object it : list) {
                String r = findEmailDeep(it, om, seen);
                if (r != null) return r;
            }
        }
        return null;
    }

    private static Object tryParseJson(String t, ObjectMapper om) {
        try {
            if (t.startsWith("[")) {
                return om.readValue(t, new TypeReference<List<Object>>() {});
            } else {
                return om.readValue(t, new TypeReference<LinkedHashMap<String, Object>>() {});
            }
        } catch (Exception e) {
            // Try double-decoded case: value is quoted JSON string
            try {
                String unquoted = om.readValue(t, String.class);
                if (unquoted != null && !unquoted.equals(t)) {
                    String ut = unquoted.trim();
                    if (isJsonObject(ut) || isJsonArray(ut)) return tryParseJson(ut, om);
                }
            } catch (Exception ignored) {}
            return null;
        }
    }

    private static boolean isJsonObject(String t) { return t.startsWith("{") && t.endsWith("}"); }
    private static boolean isJsonArray(String t) { return t.startsWith("[") && t.endsWith("]"); }
    private static boolean isBlobUrl(String v) {
        if (v == null) return false;
        return v.contains("blob.core.windows.net") || v.startsWith("/uploads/")
                || v.startsWith("http://") || v.startsWith("https://") && v.length() > 120 && v.contains("?");
    }
}
