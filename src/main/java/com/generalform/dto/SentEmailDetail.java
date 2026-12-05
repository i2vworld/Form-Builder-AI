package com.generalform.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SentEmailDetail {
    private String submissionId;
    private String personName;
    private String personEmail;
    private int missingCount;
    private String status;
    private String error;
    private LocalDateTime timestamp;
}
