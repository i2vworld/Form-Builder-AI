package com.generalform.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.*;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class FormSubmissionRequest {
    @NotBlank(message = "Submission data is required")
    private String submissionData;
    private String submittedBy;
}
