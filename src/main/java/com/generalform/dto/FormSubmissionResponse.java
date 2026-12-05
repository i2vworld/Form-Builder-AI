package com.generalform.dto;

import lombok.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class FormSubmissionResponse {
    private UUID id;
    private UUID formTemplateId;
    private String submissionData;
    private LocalDateTime submittedAt;
    private String submittedBy;
    private List<FileAttachmentResponse> attachments;
}
