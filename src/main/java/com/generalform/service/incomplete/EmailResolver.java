package com.generalform.service.incomplete;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resolves the email field id and the person's email address.
 * <p>
 * Keeps parity with frontend auto-detection in
 * {@code SubmissionsAnalytics.jsx:1218-1224} and {@code formApi.js} handling:
 * {@code type=email OR label contains "mail" OR id contains "mail"}.
 * For insurance forms where label is e.g. "Contact" and id is numeric, the
 * {@code emailFieldId} override (persisted per-form in localStorage) is honoured.
 */
@Slf4j
public final class EmailResolver {

    private static final Pattern EMAIL_RE = Pattern.compile(
            "[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}");
    private static final Pattern EMAIL_LABEL_RE = Pattern.compile("e-?mail", Pattern.CASE_INSENSITIVE);
    private static final Pattern MAIL_ID_RE = Pattern.compile("mail", Pattern.CASE_INSENSITIVE);

    private EmailResolver() {}

    public static String resolveEmailFieldId(List<Map<String, Object>> fields, String override) {
        String auto = findAutoEmail(fields);
        if (override != null && !override.isBlank()) {
            String trimmed = override.trim();
            boolean exists = fields.stream().anyMatch(f ->
                    trimmed.equals(f.get("id") != null ? f.get("id").toString() : ""));
            String effective = exists ? trimmed : auto;
            log.info("resolveEmailFieldId override={} exists={} effective={} auto={}", override, exists, effective, auto);
            return effective;
        }
        log.info("resolveEmailFieldId auto={}", auto);
        return auto;
    }

    private static String findAutoEmail(List<Map<String, Object>> fields) {
        // 1) strict: type=email
        String byType = fields.stream()
                .filter(f -> "email".equals(f.get("type")))
                .map(f -> f.get("id").toString())
                .findFirst().orElse(null);
        if (byType != null) return byType;
        // 2) label contains mail
        String byLabel = fields.stream()
                .filter(f -> EMAIL_LABEL_RE.matcher(toStr(f.get("label"))).find())
                .map(f -> f.get("id").toString())
                .findFirst().orElse(null);
        if (byLabel != null) return byLabel;
        // 3) id contains mail
        return fields.stream()
                .filter(f -> MAIL_ID_RE.matcher(toStr(f.get("id"))).find())
                .map(f -> f.get("id").toString())
                .findFirst().orElse(null);
    }

    public static String resolvePersonEmail(Map<String, Object> data,
                                            String emailFieldId,
                                            String submittedBy,
                                            ObjectMapper om) {
        if (emailFieldId != null && !emailFieldId.isBlank()) {
            Object raw = FieldValueResolver.resolve(data, emailFieldId, om);
            if (raw != null) {
                String s = raw.toString().trim();
                if (!s.isBlank()) {
                    Matcher m = EMAIL_RE.matcher(s);
                    if (m.find()) return m.group().trim();
                    // if raw is not email-like but non-blank, don't return it as email (frontend shows reason)
                    // only return if it actually looks like email; otherwise fall through to deep scan
                    if (s.contains("@") && s.contains(".")) return s; // lenient fallback
                }
            }
        }
        String deep = FieldValueResolver.findEmailDeep(data, om);
        if (deep != null) return deep;
        if (submittedBy != null) {
            Matcher m = EMAIL_RE.matcher(submittedBy.trim());
            if (m.find()) return m.group().trim();
            // submittedBy may be plain email without extra text; keep as-is if plausible
            String t = submittedBy.trim();
            if (!t.isBlank() && !t.equalsIgnoreCase("anonymous") && t.contains("@")) return t;
        }
        return null;
    }

    private static String toStr(Object o) { return o != null ? o.toString() : ""; }
}
