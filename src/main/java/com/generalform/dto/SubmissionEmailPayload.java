package com.generalform.dto;

import java.time.LocalDateTime;
import java.util.UUID;

public record SubmissionEmailPayload(
        UUID formTemplateId,
        UUID submissionId,
        String formName,
        String schemaJson,
        String submissionData,
        String submittedBy,
        LocalDateTime submittedAt,
        boolean update) {
}
