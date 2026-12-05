package com.generalform.dto;

import lombok.*;

import java.util.List;
import java.util.Map;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class ExportConfigRequest {
    private List<Map<String, Object>> columns;
    private List<Map<String, Object>> sheets;
    private Boolean expandArrayRows;
    private Boolean showFieldsUsed;
    private List<String> summaryFields;
    private List<String> summaryExtraCols;
}
