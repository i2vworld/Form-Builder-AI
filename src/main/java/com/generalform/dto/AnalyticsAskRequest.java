package com.generalform.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AnalyticsAskRequest(
        @NotBlank @Size(max = 500) String question,
        @Valid Filters filters) {

    public record Filters(
            @Size(max = 10) String dateFrom,
            @Size(max = 10) String dateTo,
            @Size(max = 120) String emptyFieldId,
            @Size(max = 120) String valueFieldId,
            @Size(max = 200) String valueMatch) {
    }
}
