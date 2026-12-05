package com.generalform.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.*;

import java.time.LocalDateTime;
import java.util.UUID;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class FormTemplateResponse {
    private UUID id;
    private String name;
    private String description;
    private String schemaJson;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    @JsonProperty("isActive")
    private boolean active;
}
