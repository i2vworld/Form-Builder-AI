package com.generalform.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EmailSendResult {
    private UUID formId;
    private int totalSubmissions;
    private int incompleteCount;
    private int emailsSent;
    private int skippedNoEmail;
    private List<SentEmailDetail> details;
    private long durationMs;
}
