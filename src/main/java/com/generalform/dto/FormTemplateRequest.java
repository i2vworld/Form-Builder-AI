package com.generalform.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.*;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class FormTemplateRequest {
    @NotBlank(message = "Form name is required")
    private String name;
    private String description;
    @NotBlank(message = "Schema is required")
    private String schemaJson;
}
