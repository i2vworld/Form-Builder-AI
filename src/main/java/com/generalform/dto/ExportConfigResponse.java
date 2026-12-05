package com.generalform.dto;

import lombok.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class ExportConfigResponse {
    private UUID formTemplateId;
    private List<Map<String, Object>> columns;
    private List<Map<String, Object>> sheets;
    private Boolean expandArrayRows;
    private Boolean showFieldsUsed;
    private List<String> summaryFields;
    private List<String> summaryExtraCols;
    private LocalDateTime updatedAt;
}
