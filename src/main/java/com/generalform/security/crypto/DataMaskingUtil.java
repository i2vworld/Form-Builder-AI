package com.generalform.security.crypto;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Collection;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PHI/PII masking for logs and audit trails (HIPAA privacy rule, GDPR principle of
 * data minimization). Emails, phone numbers, PAN/Aadhaar, credit cards and long
 * digit runs are partially masked before anything is persisted to the audit trail.
 */
public final class DataMaskingUtil {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final Pattern EMAIL = Pattern.compile("(?i)([A-Z0-9._%+-])[A-Z0-9._%+-]*(@[A-Z0-9.-]+\\.[A-Z]{2,})");
    private static final Pattern PHONE = Pattern.compile("(?<![A-Z0-9+])(\\+?\\d[\\d ()-]{7,18}\\d)(?!\\d)");
    private static final Pattern PAN = Pattern.compile("(?i)(^|[^A-Z])([A-Z]{5})(\\d{4})([A-Z])([^A-Z]|$)");
    private static final Pattern AADHAAR = Pattern.compile("(?<!\\d)(\\d{4})[ -](\\d{4})[ -](\\d{4})(?!\\d)");
    private static final Pattern CARD = Pattern.compile("(?<!\\d)(\\d{4})[ -](\\d{4})[ -](\\d{4})[ -](\\d{4})(?!\\d)");
    private static final Pattern LONG_DIGITS = Pattern.compile("(?<!\\d)(\\d{8,})(?!\\d)");

    private DataMaskingUtil() {
    }

    public static String mask(String input) {
        if (input == null || input.isBlank()) {
            return input;
        }
        String masked = input;
        masked = maskAll(masked, EMAIL, m -> m.group(1) + "***" + m.group(2));
        masked = maskAll(masked, PHONE, m -> m.group(1).startsWith("+") ? "+***" : "***");
        masked = maskAll(masked, PAN, m -> m.group(1) + m.group(2) + "****" + m.group(4) + m.group(5));
        masked = maskAll(masked, AADHAAR, m -> m.group(1) + "-****-****");
        masked = maskAll(masked, CARD, m -> m.group(1) + "-****-****-" + m.group(4));
        masked = maskAll(masked, LONG_DIGITS, m -> maskMiddle(m.group(1), 4));
        return masked;
    }

    /**
     * Masks sensitive string values inside an arbitrary object tree (recursively),
     * leaving keys intact.
     */
    public static Object mask(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof String s) {
            return mask(s);
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new java.util.LinkedHashMap<>();
            map.forEach((k, v) -> result.put(String.valueOf(k), mask(v)));
            return result;
        }
        if (value instanceof Collection<?> collection) {
            return collection.stream().map(DataMaskingUtil::mask).toList();
        }
        if (value.getClass().isArray() && value instanceof Object[] arr) {
            return java.util.Arrays.stream(arr).map(DataMaskingUtil::mask).toList();
        }
        try {
            String json = MAPPER.writeValueAsString(value);
            String maskedJson = mask(json);
            return MAPPER.readValue(maskedJson, Object.class);
        } catch (Exception e) {
            return mask(String.valueOf(value));
        }
    }

    public static String maskJson(Object value) {
        try {
            return MAPPER.writeValueAsString(mask(value));
        } catch (Exception e) {
            return mask(String.valueOf(value)).replaceAll("\"", "'");
        }
    }

    private static String maskAll(String input, Pattern pattern, java.util.function.Function<Matcher, String> replacer) {
        Matcher matcher = pattern.matcher(input);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            matcher.appendReplacement(sb, Matcher.quoteReplacement(replacer.apply(matcher)));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private static String maskMiddle(String value, int keepVisible) {
        if (value == null || value.length() <= keepVisible) {
            return value == null ? "" : value;
        }
        int keep = Math.min(keepVisible, 3);
        return value.substring(0, keep) + "*".repeat(value.length() - keep);
    }
}