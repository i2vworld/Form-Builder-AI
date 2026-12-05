package com.generalform.controller;

import com.generalform.dto.EmailResponseTemplateDto;
import com.generalform.service.SubmissionEmailService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/email-response")
@RequiredArgsConstructor
public class EmailResponseController {

    private final SubmissionEmailService submissionEmailService;

    @GetMapping("/templates")
    public List<EmailResponseTemplateDto> templates() {
        return submissionEmailService.listTemplates();
    }

    @GetMapping(value = "/preview", produces = MediaType.TEXT_HTML_VALUE)
    public String preview(
            @RequestParam UUID formId,
            @RequestParam(required = false) String templateId,
            @RequestParam(required = false) UUID submissionId) {
        return submissionEmailService.preview(formId, templateId, submissionId);
    }
}
