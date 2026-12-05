package com.generalform.service.incomplete;

import com.generalform.dto.IncompleteSubmissionAnalysis;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

import java.util.Optional;
import java.util.UUID;

/**
 * Renders {@code email-form.html}.<p>
 * Contract — variables required by template (verified against
 * {@code email-form.html:24-30,36-42,73-90,104-108,129}):
 * {@code formName, personName, personEmail, completionPercent, filledCount,
 *  missingCount, totalFields, missingFields, formId, submissionId,
 *  fillFormUrl, actionUrl, frontendUrl}.<p>
 * URL parity:
 * <ul>
 *   <li>{@code fillFormUrl} = {@code frontendUrl + "/careers/forms/fill/" + formId + "/" + submissionId}
 *       matches {@code App.jsx:292-293} routes + {@code formApi.js:getFrontendOrigin()} (Origin header fallback).</li>
 *   <li>{@code actionUrl} = {@code baseUrl + "/api/forms/" + formId + "/submit-missing-fields"}
 *       matches {@code IncompleteSubmissionEmailController.java:39}.</li>
 * </ul>
 * Both {@code Submissions.jsx} and {@code SubmissionsAnalytics.jsx} can trigger
 * {@code incompleteEmailApi.sendOne/sendAll/preview}; this renderer guarantees
 * the preview HTML never throws (returns safe fallback on exception).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EmailRenderer {

    private final TemplateEngine templateEngine;

    @Value("${app.base-url:http://localhost:8080}")
    private String baseUrl;

    @Value("${app.frontend-url:http://localhost:3000}")
    private String frontendUrl;

    public String render(UUID formId, String formName,
                         IncompleteSubmissionAnalysis analysis,
                         String frontendUrlOverride) {
        try {
            String effectiveFrontend = resolveFrontendUrl(frontendUrlOverride);

            Context ctx = new Context();
            ctx.setVariable("formName", formName != null ? formName : "Form");
            ctx.setVariable("personName", Optional.ofNullable(analysis.getPersonName()).filter(s -> !s.isBlank()).orElse("Applicant"));
            ctx.setVariable("personEmail", analysis.getPersonEmail());
            ctx.setVariable("missingCount", analysis.getMissingCount());
            ctx.setVariable("filledCount", analysis.getFilledCount());
            ctx.setVariable("totalFields", analysis.getTotalFields());
            ctx.setVariable("completionPercent", calculatePercent(analysis));
            ctx.setVariable("missingFields", analysis.getMissingFields() != null ? analysis.getMissingFields() : java.util.List.of());
            ctx.setVariable("formId", formId.toString());
            ctx.setVariable("submissionId", analysis.getSubmissionId());
            // Must stay in sync with App.jsx
            ctx.setVariable("fillFormUrl", effectiveFrontend + "/careers/forms/fill/" + formId + "/" + analysis.getSubmissionId());
            ctx.setVariable("actionUrl", baseUrl.replaceAll("/+$", "") + "/api/forms/" + formId + "/submit-missing-fields");
            ctx.setVariable("frontendUrl", effectiveFrontend);
            return templateEngine.process("email-form", ctx);
        } catch (Exception e) {
            log.error("Failed to render email-form for {}: {}", formId, e.getMessage(), e);
            // graceful fallback — never propagate 500 to controller (frontend has hard-coded retry for 500)
            return "<html><body><p>Unable to render email preview for form " + formId + ".</p>"
                    + "<p>Missing: " + (analysis.getMissingCount()) + " fields. "
                    + "<a href=\"" + resolveFrontendUrl(frontendUrlOverride) + "/careers/forms/fill/" + formId + "/" + analysis.getSubmissionId() + "\">Complete your application</a></p></body></html>";
        }
    }

    private String resolveFrontendUrl(String override) {
        String effective = (override != null && !override.isBlank())
                ? override.replaceAll("/+$", "")
                : frontendUrl.replaceAll("/+$", "");
        // formApi.js:getFrontendOrigin sends Origin (e.g. https://app.i2v.com) or VITE_FORMAPI_BASE_URL origin;
        // controller passes Origin header as frontendUrlOverride. If caller sent full API URL, strip to origin.
        if (effective.contains("/api")) {
            try {
                java.net.URI uri = new java.net.URI(effective);
                String origin = uri.getScheme() + "://" + uri.getAuthority();
                if (origin != null && !origin.contains("null")) return origin;
            } catch (Exception ignored) {
                // fallback split
            }
            int idx = effective.indexOf("/api");
            if (idx > 0) return effective.substring(0, idx).replaceAll("/+$", "");
        }
        return effective;
    }

    private String calculatePercent(IncompleteSubmissionAnalysis a) {
        if (a.getTotalFields() == 0) return "0%";
        long percent = Math.round((a.getFilledCount() * 100.0) / a.getTotalFields());
        percent = Math.max(0, Math.min(100, percent));
        return percent + "%";
    }
}
