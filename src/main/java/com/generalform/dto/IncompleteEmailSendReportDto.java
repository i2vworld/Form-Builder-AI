package com.generalform.dto;

import lombok.*;

import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class IncompleteEmailSendReportDto {
    private UUID id;
    private UUID formId;
    private String mode;
    private int totalSubmissions;
    private int incompleteCount;
    private int emailsSent;
    private int skippedNoEmail;
    private int failedCount;
    private String triggeredBy;
    private String detailsJson;
    private LocalDateTime createdAt;
}
