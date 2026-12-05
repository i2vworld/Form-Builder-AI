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
public class IncompleteSubmissionAnalysis {
    @JsonAlias({"id", "subId"})
    @JsonProperty("submissionId")
    private String submissionId;

    private int filledCount;
    private int totalFields;
    private int missingCount;
    private String personName;
    private String personEmail;
    private boolean emailFieldPresent;
    private List<MissingFieldInfo> missingFields;

    /** Alias for frontend compat: {@code id} / {@code subId} both resolve to {@code submissionId}. */
    @JsonProperty("id")
    public String getId() { return submissionId; }

    @JsonProperty("subId")
    public String getSubId() { return submissionId; }
}
