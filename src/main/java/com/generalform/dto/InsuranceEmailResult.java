package com.generalform.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InsuranceEmailResult {
    private int totalRows;
    private int emailsSent;
    private int failed;
    private int skippedNoEmail;
    private int filesAttachedCount;
    private List<InsuranceEmailDetail> details;
}
