package com.generalform.batch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.generalform.entity.FormSubmission;
import lombok.RequiredArgsConstructor;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.core.annotation.BeforeStep;
import org.springframework.batch.item.ItemProcessor;
import org.springframework.context.annotation.Scope;
import org.springframework.context.annotation.ScopedProxyMode;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

/**
 * Maps an imported row (header -> value) to a FormSubmission entity,
 * serializing the row as JSON submission data. Job parameters (formId,
 * submittedBy) are read from the StepExecution via {@link BeforeStep} so no
 * SpEL evaluation happens at application startup.
 */
@Component
@Scope(value = "step", proxyMode = ScopedProxyMode.TARGET_CLASS)
@RequiredArgsConstructor
public class SubmissionItemProcessor implements ItemProcessor<Map<String, String>, FormSubmission> {

    private final ObjectMapper objectMapper;

    private UUID formId;
    private String submittedBy;

    @BeforeStep
    public void init(StepExecution stepExecution) {
        JobParameters parameters = stepExecution.getJobParameters();
        this.formId = UUID.fromString(parameters.getString("formId"));
        this.submittedBy = parameters.getString("submittedBy", "BATCH_IMPORT");
    }

    @Override
    public FormSubmission process(Map<String, String> row) {
        try {
            return FormSubmission.builder()
                    .formTemplateId(formId)
                    .submissionData(objectMapper.writeValueAsString(row))
                    .submittedBy(submittedBy)
                    .submittedAt(LocalDateTime.now())
                    .build();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize imported row", e);
        }
    }
}