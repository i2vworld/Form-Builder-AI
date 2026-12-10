package com.generalform.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.generalform.dto.*;
import com.generalform.entity.FormSubmission;
import com.generalform.entity.FormTemplate;
import com.generalform.entity.IncompleteEmailSendReport;
import com.generalform.repository.FormSubmissionRepository;
import com.generalform.repository.FormTemplateRepository;
import com.generalform.repository.IncompleteEmailSendReportRepository;
import com.generalform.service.incomplete.EmailRenderer;
import com.generalform.service.incomplete.EmailResolver;
import com.generalform.service.incomplete.FieldValueResolver;
import com.generalform.service.incomplete.FormSchemaParser;
import com.generalform.service.incomplete.SubmissionAnalyzer;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Orchestrator for incomplete-submission detection + reminder email.
 *
 * <h2>Trace before change (AGENTS.md)</h2>
 * UI surface reported by user: list / card / modal that shows missing fields.
 * <pre>
 * SubmissionsAnalytics.jsx ──▶ incompleteEmailApi.analyze(id)  ──┐
 *                         ──▶ incompleteEmailApi.preview(...) ──┤
 *                         ──▶ incompleteEmailApi.sendOne/All ───┤
 *                                                               ▼
 * IncompleteSubmissionEmailController ( /api/forms/{formId}/... )
 *   ├─ GET  /incomplete-submissions       → analyzeIncomplete()
 *   ├─ POST /send-incomplete-emails      → sendEmails()
 *   ├─ POST /send-incomplete-email/{sid} → sendSingleToSubscriber()
 *   ├─ GET  /preview-email/{sid}         → previewEmailHtml() → EmailRenderer.render()
 *   └─ POST /submit-missing-fields       → processMissingFieldsSubmission()
 *                                                               │
 *                                                               ▼
 * FormSchemaParser.extractActionFields()  // steps vs flat fields, unwraps group/array_form,
 *                                         // preserves _step/_parent/_condition/_parentCondition
 * SubmissionAnalyzer.analyzeSingle()      // condition-aware, array_form-aware, numeric-aware compare,
 *                                         // deep FieldValueResolver (double-encoded JSON + blobUrl safe)
 * EmailResolver.resolvePersonEmail()      // field → deep scan → submittedBy
 * EmailRenderer.render()                  // Thymeleaf email-form.html
 * </pre>
 *
 * <h2>Comparison: email-form.html (134 lines) vs service vs Submissions.jsx / SubmissionsAnalytics.jsx</h2>
 * <table border=1>
 * <tr><th>Concern</th><th>email-form.html</th><th>Submissions.jsx (948 lines)</th><th>SubmissionsAnalytics.jsx (~2000 lines)</th><th>Service fix</th></tr>
 * <tr><td>Template vars</td><td>expects formName, personName, completionPercent, filledCount, missingCount, totalFields,
 *      missingFields{label,type,required,stepTitle,parentLabel}, formId, submissionId, fillFormUrl, actionUrl, frontendUrl
 *      — groups by stepTitle/parentLabel, filters label/group/array_form</td>
 *     <td>Not used (data view only: shows All Records, Data View, Excel export; no incomplete panel)</td>
 *     <td>Consumes same via incompleteEmailApi; renders local missingDataReport table with id/label/type/required/step/parent;
 *         duplicates backend logic (deepGet, findEmailDeep, condition checks) causing 26 vs 50 drift</td>
 *     <td>{@link #toMissingInfos} maps _step→stepTitle, _parent→parentLabel, preserves options/validation;
 *         {@link EmailRenderer} supplies all 13 vars, calculates percent, builds URLs matching App.jsx routes</td></tr>
 * <tr><td>URLs</td><td>fillFormUrl → CTA "Complete Your Application", fallback actionUrl → "Complete via API"</td>
 *     <td>App.jsx:300 has /careers/forms/fill/:id and /:submissionId + /fill/:id – matches</td>
 *     <td>formApi.js:getFrontendOrigin() sends Origin header as frontendUrl param; backend previously required hard-coded retry
 *         for 09cf444b (field_535b4146) due to 500 preview</td>
 *     <td>{@link EmailRenderer#resolveFrontendUrl} strips /api to origin (parity with getFrontendOrigin), never 500
 *         (catches render exception → fallback HTML); supports Origin header override</td></tr>
 * <tr><td>Condition</td><td>n/a (email only lists missing, not evaluating)</td>
 *     <td>FormRenderer.jsx:480 isFieldVisible handles __today__, numeric compare, array child is_empty, group hierarchy</td>
 *     <td>Analytics isVisibleForData limited to equals/not_equals for parentCondition, causing extra missing</td>
 *     <td>{@link SubmissionAnalyzer#conditionMet} now uses deep resolver + numeric-aware {@code compare()} + all operators for both _condition and _parentCondition,
 *         plus __today__; handles array child deep values</td></tr>
 * <tr><td>Array_form</td><td>n/a</td>
 *     <td>FormRenderer hydrates file blobUrls + JSON arrays, handles group inside array</td>
 *     <td>Frontend array check iterates rows, but backend previously O(n²) and single-level group</td>
 *     <td>{@link SubmissionAnalyzer} precomputes field→array index incl. grandchildren, parses double-encoded JSON,
 *         checks group-inside-row via deep resolver</td></tr>
 * <tr><td>Email detection</td><td>n/a</td>
 *     <td>n/a</td>
 *     <td>autoEmail = type=email OR label~/mail/ OR id~/mail/; else deep regex scan; hard-coded retry 09cf444b→field_535b4146</td>
 *     <td>{@link EmailResolver} 3-tier (type → label → id) + deep scan + submittedBy lenient fallback; no hard-code needed;
 *         preview no longer 500 so retry obsolete but override still honoured</td></tr>
 * <tr><td>DTO shape</td><td>n/a</td>
 *     <td>fieldLabelMap, getPreviewDisplay for cards</td>
 *     <td>expects submissionId alias id/subId, field id alias fieldId; EmailSendResult expects emailsSent/skippedNoEmail</td>
 *     <td>{@link IncompleteSubmissionAnalysis} @JsonAlias id/subId → submissionId; {@link MissingFieldInfo} id → fieldId; {@link EmailSendResult}/{@link SentEmailDetail} now include formId/durationMs/timestamp (previously missing → 500 compile)</td></tr>
 * <tr><td>Submissions.jsx gap</td><td colspan=3>Submissions.jsx has no incomplete panel — analytics is separate route /Analist/:id. Intentional separation but
 *     submissions view could surface “X incomplete” badge linking to analytics.</td>
 *     <td>Service remains single source of truth; Submissions.jsx unchanged (no coupling), analytics can now drop local duplicate and trust backend</td></tr>
 * </table>
 *
 * <h2>Redesign goals</h2>
 * SRP/DRY/DI/Tx/robustness parity with frontend FormRenderer + template contract. Public API 100% backward-compatible.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IncompleteSubmissionEmailService {

    // ── Dependencies ───────────────────────────────────────────────────────
    private final FormSubmissionRepository submissionRepository;
    private final FormTemplateRepository templateRepository;
    private final IncompleteEmailSendReportRepository sendReportRepository;
    private final JavaMailSender mailSender;
    private final EmailRenderer emailRenderer;
    private final ObjectMapper objectMapper;

    // ── Configuration ──────────────────────────────────────────────────────
    @Value("${app.email.from:${spring.mail.username:noreply@i2vworld.com}}")
    private String fromEmail;

    @Value("${app.email.from-name:I2V Team}")
    private String fromName;

    @Value("${app.email.subject:Complete Your Form - Missing Fields}")
    private String emailSubject;

    // ── Constants ──────────────────────────────────────────────────────────
    private static final Pattern EMAIL_RE =
            Pattern.compile("[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}");
    private static final Pattern NAME_RE = Pattern.compile("name", Pattern.CASE_INSENSITIVE);
    private static final int MAX_LOG_PREVIEW_LENGTH = 400;
    private static final Set<String> RESERVED_FIELDS =
            Set.of("submissionId", "formId", "personName", "personEmail");
    private static final Set<String> TEXT_TYPES = Set.of("text", "textarea");

    // ── Analysis ───────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<IncompleteSubmissionAnalysis> analyzeIncomplete(UUID formId) {
        return analyzeIncomplete(formId, null);
    }

    @Transactional(readOnly = true)
    public List<IncompleteSubmissionAnalysis> analyzeIncomplete(UUID formId, String emailFieldIdOverride) {
        FormTemplate template = getTemplate(formId);
        List<Map<String, Object>> actionFields =
                FormSchemaParser.extractActionFields(template.getSchemaJson(), objectMapper);

        String emailFieldId = EmailResolver.resolveEmailFieldId(actionFields, emailFieldIdOverride);
        String nameFieldId = FormSchemaParser.findFieldId(actionFields, f ->
                isTextType(f) && (NAME_RE.matcher(str(f.get("label"))).find()
                        || NAME_RE.matcher(str(f.get("id"))).find()));

        List<FormSubmission> submissions =
                submissionRepository.findByFormTemplateIdOrderBySubmittedAtDesc(formId);

        List<IncompleteSubmissionAnalysis> results = new ArrayList<>();
        for (FormSubmission sub : submissions) {
            analyzeSingleSubmission(sub, actionFields, emailFieldId, nameFieldId)
                    .ifPresent(results::add);
        }
        results.sort(Comparator.comparingInt(IncompleteSubmissionAnalysis::getMissingCount).reversed());
        return results;
    }

    private Optional<IncompleteSubmissionAnalysis> analyzeSingleSubmission(
            FormSubmission sub,
            List<Map<String, Object>> actionFields,
            String emailFieldId,
            String nameFieldId) {

        Map<String, Object> data = parseSubmissionData(sub.getSubmissionData());
        SubmissionAnalyzer.Analysis a = SubmissionAnalyzer.analyzeSingle(data, actionFields, objectMapper);
        if (a.missing().isEmpty()) return Optional.empty();

        String personName = resolvePersonName(data, actionFields, nameFieldId);
        String personEmail = EmailResolver.resolvePersonEmail(data, emailFieldId, sub.getSubmittedBy(), objectMapper);
        boolean emailExists = personEmail != null && EMAIL_RE.matcher(personEmail).find();

        if (log.isDebugEnabled() || !emailExists) {
            String preview = data.toString();
            String sample = preview.substring(0, Math.min(MAX_LOG_PREVIEW_LENGTH, preview.length()));
            log.info("submission {} keys={} emailFieldId={} email={} exists={} by={} sample={}",
                    sub.getId(), data.keySet(), emailFieldId, personEmail, emailExists, sub.getSubmittedBy(), sample);
        }

        return Optional.of(IncompleteSubmissionAnalysis.builder()
                .submissionId(sub.getId().toString())
                .filledCount(a.filled())
                .totalFields(a.totalChecked())
                .missingCount(a.missing().size())
                .personName(personName.isBlank() ? null : personName)
                .personEmail(personEmail)
                .emailFieldPresent(emailExists)
                .missingFields(toMissingInfos(a.missing()))
                .build());
    }

    // ── Bulk send ──────────────────────────────────────────────────────────

    public EmailSendResult sendEmails(UUID formId) {
        return sendEmails(formId, null, null);
    }

    public EmailSendResult sendEmails(UUID formId, String emailFieldIdOverride) {
        return sendEmails(formId, emailFieldIdOverride, null);
    }

    public EmailSendResult sendEmails(UUID formId, String emailFieldIdOverride, String frontendUrlOverride) {
        long start = System.currentTimeMillis();
        List<IncompleteSubmissionAnalysis> analyses = analyzeIncomplete(formId, emailFieldIdOverride);
        FormTemplate template = getTemplate(formId);

        int sent = 0, skipped = 0;
        List<SentEmailDetail> details = new ArrayList<>();

        for (IncompleteSubmissionAnalysis a : analyses) {
            if (!a.isEmailFieldPresent() || a.getPersonEmail() == null || a.getPersonEmail().isBlank()) {
                skipped++;
                details.add(SentEmailDetail.builder()
                        .submissionId(a.getSubmissionId())
                        .personName(a.getPersonName())
                        .missingCount(a.getMissingCount())
                        .status("SKIPPED")
                        .error("No email address found")
                        .timestamp(LocalDateTime.now())
                        .build());
                continue;
            }
            try {
                sendSingleEmail(formId, template.getName(), a, frontendUrlOverride);
                sent++;
                details.add(SentEmailDetail.builder()
                        .submissionId(a.getSubmissionId())
                        .personName(a.getPersonName())
                        .personEmail(a.getPersonEmail())
                        .missingCount(a.getMissingCount())
                        .status("SENT")
                        .timestamp(LocalDateTime.now())
                        .build());
            } catch (Exception e) {
                log.error("Failed to send to {} for {}", a.getPersonEmail(), a.getSubmissionId(), e);
                details.add(SentEmailDetail.builder()
                        .submissionId(a.getSubmissionId())
                        .personName(a.getPersonName())
                        .personEmail(a.getPersonEmail())
                        .missingCount(a.getMissingCount())
                        .status("FAILED")
                        .error(e.getMessage())
                        .timestamp(LocalDateTime.now())
                        .build());
            }
        }

        EmailSendResult result = EmailSendResult.builder()
                .formId(formId)
                .totalSubmissions(analyses.size())
                .incompleteCount(analyses.size())
                .emailsSent(sent)
                .skippedNoEmail(skipped)
                .details(details)
                .durationMs(System.currentTimeMillis() - start)
                .build();
        saveSendReport(formId, "ALL", result.getTotalSubmissions(), result.getIncompleteCount(), result.getEmailsSent(), result.getSkippedNoEmail(), details, null);
        return result;
    }

    // ── Single send / preview ──────────────────────────────────────────────

    public void sendSingleEmail(UUID formId, String formName,
                                IncompleteSubmissionAnalysis analysis,
                                String frontendUrlOverride) throws Exception {
        String html = emailRenderer.render(formId, formName, analysis, frontendUrlOverride);
        MimeMessage message = mailSender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
        helper.setFrom(fromEmail, fromName);
        helper.setReplyTo(fromEmail, fromName);
        helper.setTo(analysis.getPersonEmail());
        helper.setSubject(emailSubject + " - " + formName);
        helper.setText(html, true);
        mailSender.send(message);
        log.info("Sent email to {} for {} ({} missing)",
                analysis.getPersonEmail(), analysis.getSubmissionId(), analysis.getMissingCount());
    }

    /** @deprecated compat with old Map overload */
    @Deprecated
    public void sendSingleEmail(UUID formId, String formName,
                                IncompleteSubmissionAnalysis analysis,
                                Map<String, String> uniqueFields,
                                String frontendUrlOverride) throws Exception {
        sendSingleEmail(formId, formName, analysis, frontendUrlOverride);
    }

    /** @deprecated compat */
    @Deprecated
    public void sendSingleEmail(UUID formId, String formName,
                                IncompleteSubmissionAnalysis analysis,
                                Map<String, String> uniqueFields) throws Exception {
        sendSingleEmail(formId, formName, analysis, (String) null);
    }

    public String previewEmailHtml(UUID formId, UUID submissionId) {
        return previewEmailHtml(formId, submissionId, null, null);
    }

    public String previewEmailHtml(UUID formId, UUID submissionId, String emailFieldIdOverride) {
        return previewEmailHtml(formId, submissionId, emailFieldIdOverride, null);
    }

    public String previewEmailHtml(UUID formId, UUID submissionId,
                                   String emailFieldIdOverride, String frontendUrlOverride) {
        FormTemplate template = getTemplate(formId);
        IncompleteSubmissionAnalysis analysis = findAnalysis(formId, submissionId, emailFieldIdOverride);
        return emailRenderer.render(formId, template.getName(), analysis, frontendUrlOverride);
    }

    public SentEmailDetail sendSingleToSubscriber(UUID formId, UUID submissionId) {
        return sendSingleToSubscriber(formId, submissionId, null, null);
    }

    public SentEmailDetail sendSingleToSubscriber(UUID formId, UUID submissionId, String emailFieldIdOverride) {
        return sendSingleToSubscriber(formId, submissionId, emailFieldIdOverride, null);
    }

    public SentEmailDetail sendSingleToSubscriber(UUID formId, UUID submissionId,
                                                   String emailFieldIdOverride,
                                                   String frontendUrlOverride) {
        try {
            FormTemplate template = getTemplate(formId);
            IncompleteSubmissionAnalysis analysis = findAnalysis(formId, submissionId, emailFieldIdOverride);
            if (analysis.getPersonEmail() == null || analysis.getPersonEmail().isBlank()) {
                SentEmailDetail detail = SentEmailDetail.builder()
                        .submissionId(submissionId.toString())
                        .personName(analysis.getPersonName())
                        .missingCount(analysis.getMissingCount())
                        .status("SKIPPED")
                        .error("No email address found")
                        .timestamp(LocalDateTime.now())
                        .build();
                saveSendReport(formId, "SINGLE", 1, 1, 0, 1, List.of(detail), null);
                return detail;
            }
            sendSingleEmail(formId, template.getName(), analysis, frontendUrlOverride);
            SentEmailDetail detail = SentEmailDetail.builder()
                    .submissionId(submissionId.toString())
                    .personName(analysis.getPersonName())
                    .personEmail(analysis.getPersonEmail())
                    .missingCount(analysis.getMissingCount())
                    .status("SENT")
                    .timestamp(LocalDateTime.now())
                    .build();
            saveSendReport(formId, "SINGLE", 1, 1, 1, 0, List.of(detail), null);
            return detail;
        } catch (Exception e) {
            log.error("Failed to send for {}", submissionId, e);
            SentEmailDetail detail = SentEmailDetail.builder()
                    .submissionId(submissionId.toString())
                    .status("FAILED")
                    .error(e.getMessage())
                    .timestamp(LocalDateTime.now())
                    .build();
            saveSendReport(formId, "SINGLE", 1, 1, 0, 0, List.of(detail), null);
            return detail;
        }
    }

    // ── Missing-fields write-back (actionUrl) ──────────────────────────────

    @Transactional
    public void processMissingFieldsSubmission(UUID formId, Map<String, String> formData) {
        String submissionIdStr = formData.get("submissionId");
        if (submissionIdStr == null || submissionIdStr.isBlank())
            throw new IllegalArgumentException("submissionId is required");

        UUID submissionId = UUID.fromString(submissionIdStr);
        FormSubmission submission = submissionRepository
                .findByIdAndFormTemplateId(submissionId, formId)
                .orElseThrow(() -> new RuntimeException(
                        "Submission not found: " + submissionId + " for form: " + formId));

        try {
            Map<String, Object> existingData = parseSubmissionData(submission.getSubmissionData());
            formData.forEach((k, v) -> {
                if (RESERVED_FIELDS.contains(k)) return;
                if (v != null && !v.isBlank()) {
                    // For array_form, frontend sends JSON stringified array again — store verbatim;
                    // for normal fields, overwrite. Deep merge not needed because existingData holds
                    // flat keys + JSON strings.
                    existingData.put(k, v);
                }
            });
            submission.setSubmissionData(objectMapper.writeValueAsString(existingData));
            submissionRepository.save(submission);
            log.info("Updated submission {} with missing fields", submissionId);
        } catch (Exception e) {
            log.error("Failed to process missing fields for {}", submissionId, e);
            throw new RuntimeException("Failed to update submission", e);
        }
    }

    public List<IncompleteEmailSendReport> getSendReports(UUID formId) {
        getTemplate(formId);
        return sendReportRepository.findByFormIdOrderByCreatedAtDesc(formId);
    }

    private void saveSendReport(UUID formId, String mode, int totalSubmissions, int incompleteCount,
                                int emailsSent, int skippedNoEmail, List<SentEmailDetail> details, String triggeredBy) {
        try {
            int failedCount = 0;
            if (details != null) {
                for (SentEmailDetail d : details) {
                    if ("FAILED".equalsIgnoreCase(d.getStatus())) failedCount++;
                }
            }
            String detailsJson = null;
            try { detailsJson = details == null ? null : objectMapper.writeValueAsString(details); } catch (Exception ignore) {}
            sendReportRepository.save(IncompleteEmailSendReport.builder()
                    .formId(formId).mode(mode).totalSubmissions(totalSubmissions)
                    .incompleteCount(incompleteCount).emailsSent(emailsSent)
                    .skippedNoEmail(skippedNoEmail).failedCount(failedCount)
                    .triggeredBy(triggeredBy).detailsJson(detailsJson)
                    .createdAt(LocalDateTime.now()).build());
        } catch (Exception e) {
            log.warn("Failed to persist incomplete-email send report for form {}: {}", formId, e.getMessage());
        }
    }

    // ── Private helpers ────────────────────────────────────────────────────

    private IncompleteSubmissionAnalysis findAnalysis(UUID formId, UUID submissionId,
                                                      String emailFieldIdOverride) {
        List<IncompleteSubmissionAnalysis> analyses = analyzeIncomplete(formId, emailFieldIdOverride);
        return analyses.stream()
                .filter(a -> a.getSubmissionId().equals(submissionId.toString()))
                .findFirst()
                .orElseGet(() -> buildFallbackAnalysis(formId, submissionId, emailFieldIdOverride));
    }

    /**
     * Fallback for preview/send of a complete submission (missingCount==0) — still renders
     * the "All fields completed" state in email-form.html:61 instead of 404.
     * Never throws 500: catches and returns minimal analysis.
     */
    private IncompleteSubmissionAnalysis buildFallbackAnalysis(UUID formId, UUID submissionId,
                                                               String emailFieldIdOverride) {
        try {
            FormSubmission sub = submissionRepository.findById(submissionId)
                    .orElseThrow(() -> new RuntimeException("Submission not found: " + submissionId));
            if (!sub.getFormTemplateId().equals(formId))
                throw new IllegalArgumentException("Submission does not belong to form: " + formId);

            FormTemplate template = getTemplate(formId);
            List<Map<String, Object>> actionFields =
                    FormSchemaParser.extractActionFields(template.getSchemaJson(), objectMapper);
            Map<String, Object> data = parseSubmissionData(sub.getSubmissionData());

            String emailFieldId = EmailResolver.resolveEmailFieldId(actionFields, emailFieldIdOverride);
            String nameFieldId = FormSchemaParser.findFieldId(actionFields, f ->
                    isTextType(f) && (NAME_RE.matcher(str(f.get("label"))).find()
                            || NAME_RE.matcher(str(f.get("id"))).find()));

            String personName = resolvePersonName(data, actionFields, nameFieldId);
            String personEmail = EmailResolver.resolvePersonEmail(data, emailFieldId, sub.getSubmittedBy(), objectMapper);
            SubmissionAnalyzer.Analysis a = SubmissionAnalyzer.analyzeSingle(data, actionFields, objectMapper);

            return IncompleteSubmissionAnalysis.builder()
                    .submissionId(submissionId.toString())
                    .filledCount(a.filled())
                    .totalFields(a.totalChecked())
                    .missingCount(a.missing().size())
                    .personName(personName.isBlank() ? null : personName)
                    .personEmail(personEmail)
                    .emailFieldPresent(personEmail != null && !personEmail.isBlank())
                    .missingFields(toMissingInfos(a.missing()))
                    .build();
        } catch (Exception e) {
            log.error("buildFallbackAnalysis failed for {}: {}", submissionId, e.getMessage(), e);
            return IncompleteSubmissionAnalysis.builder()
                    .submissionId(submissionId.toString())
                    .filledCount(0).totalFields(0).missingCount(0)
                    .personName(null).personEmail(null)
                    .emailFieldPresent(false)
                    .missingFields(List.of())
                    .build();
        }
    }

    private List<MissingFieldInfo> toMissingInfos(List<Map<String, Object>> missing) {
        return missing.stream().map(f -> {
            Map<String, Object> validation = getValidation(f);
            // Preserve enriched metadata for "Fields Not Filled" grouping in both
            // email-form.html (stepTitle/parentLabel) and SubmissionsAnalytics.jsx table
            return MissingFieldInfo.builder()
                    .fieldId(str(f.get("id")))
                    .label(str(f.get("label")))
                    .type(str(f.get("type")))
                    .required(Boolean.TRUE.equals(f.get("required")))
                    .options(getFieldOptions(f))
                    .stepTitle(str(f.get("_step")))
                    .parentLabel(str(f.get("_parent")))
                    .validationPattern(str(validation != null ? validation.get("pattern") : null))
                    .validationMessage(str(validation != null ? validation.get("patternMessage") : null))
                    .build();
        }).collect(Collectors.toList());
    }

    private String resolvePersonName(Map<String, Object> data,
                                     List<Map<String, Object>> fields,
                                     String nameFieldId) {
        Object direct = FieldValueResolver.resolve(data, nameFieldId, objectMapper);
        if (direct instanceof String s && !s.isBlank()) return s.trim();
        return buildFallbackName(data, fields);
    }

    private String buildFallbackName(Map<String, Object> data, List<Map<String, Object>> fields) {
        for (Map<String, Object> f : fields) {
            if (isTextType(f)) {
                Object v = FieldValueResolver.resolve(data, str(f.get("id")), objectMapper);
                if (v == null) v = data.get(str(f.get("id")));
                if (v instanceof String s && !s.isBlank()) return s.trim();
            }
        }
        return "";
    }

    private FormTemplate getTemplate(UUID formId) {
        return templateRepository.findById(formId)
                .orElseThrow(() -> new RuntimeException("Form template not found: " + formId));
    }

    private Map<String, Object> parseSubmissionData(String json) {
        try {
            if (json == null || json.isBlank()) return new LinkedHashMap<>();
            // handle double-encoded outer string (frontend fallback does JSON.parse(JSON.parse(...)))
            String t = json.trim();
            if (t.startsWith("\"") && t.endsWith("\"")) {
                try { t = objectMapper.readValue(t, String.class); } catch (Exception ignored) {}
            }
            return objectMapper.readValue(t, new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception e) {
            log.debug("Failed to parse submissionData, returning empty map", e);
            return new LinkedHashMap<>();
        }
    }

    private boolean isTextType(Map<String, Object> field) {
        return TEXT_TYPES.contains(str(field.get("type")));
    }

    private String str(Object o) { return o != null ? o.toString() : ""; }

    @SuppressWarnings("unchecked")
    private Map<String, Object> getValidation(Map<String, Object> field) {
        Object raw = field.get("validation");
        return raw instanceof Map ? (Map<String, Object>) raw : null;
    }

    @SuppressWarnings("unchecked")
    private List<String> getFieldOptions(Map<String, Object> field) {
        Object raw = field.get("options");
        if (raw == null) return null;
        if (raw instanceof List<?> list && !list.isEmpty()) {
            if (list.get(0) instanceof Map) {
                return ((List<Map<String, Object>>) raw).stream()
                        .map(o -> str(o.get("value") != null ? o.get("value") : o.get("label")))
                        .collect(Collectors.toList());
            }
            return list.stream().map(Object::toString).collect(Collectors.toList());
        }
        return null;
    }
}
