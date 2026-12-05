package com.generalform.dto;

import lombok.*;

import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EmailSendReportDto {
    private UUID id;
    private String reportType;
    private int totalRows;
    private int emailsSent;
    private int failedCount;
    private int skippedNoEmail;
    private int filesAttachedCount;
    private String detailsJson;
    private LocalDateTime createdAt;
}
