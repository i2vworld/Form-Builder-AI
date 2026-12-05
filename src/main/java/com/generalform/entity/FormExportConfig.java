package com.generalform.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "Form_Export_Configs")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class FormExportConfig {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "form_template_id", nullable = false, unique = true)
    private UUID formTemplateId;

    @Column(name = "columns_json", columnDefinition = "NVARCHAR(MAX)")
    private String columnsJson;

    @Column(name = "sheets_json", columnDefinition = "NVARCHAR(MAX)")
    private String sheetsJson;

    @Column(name = "expand_array_rows")
    private Boolean expandArrayRows;

    @Column(name = "show_fields_used")
    private Boolean showFieldsUsed;

    @Column(name = "summary_fields_json", columnDefinition = "NVARCHAR(MAX)")
    private String summaryFieldsJson;

    @Column(name = "summary_extra_cols_json", columnDefinition = "NVARCHAR(MAX)")
    private String summaryExtraColsJson;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    protected void onSave() {
        updatedAt = LocalDateTime.now();
    }
}
