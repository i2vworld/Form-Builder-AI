package com.generalform.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MissingFieldInfo {
    @JsonAlias({"id"})
    @JsonProperty("fieldId")
    private String fieldId;

    private String label;
    private String type;
    private boolean required;
    private List<String> options;
    private String stepTitle;
    private String parentLabel;
    private String validationPattern;
    private String validationMessage;

    /** Frontend compat: `id` is alias of `fieldId` (analytics expects `id`). */
    @JsonProperty("id")
    public String getId() { return fieldId; }
}
