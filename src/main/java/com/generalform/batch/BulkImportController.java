package com.generalform.batch;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Tag(name = "Batch", description = "Enterprise bulk import jobs (CSV / XLSX)")
@RestController
@RequestMapping("/api/batch")
@RequiredArgsConstructor
public class BulkImportController {

    private final JobLauncher jobLauncher;
    private final Job bulkImportJob;
    private final JobExplorer jobExplorer;

    @Operation(summary = "Submit a CSV/XLSX file for bulk import into a form (async job)")
    @PostMapping("/import")
    public Map<String, Object> importFile(@RequestParam("file") MultipartFile file,
                                          @RequestParam UUID formId,
                                          Authentication authentication) {
        if (file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File is empty");
        }
        String fileName = file.getOriginalFilename() == null ? "import.xlsx" : file.getOriginalFilename();
        if (!fileName.toLowerCase().endsWith(".csv") && !fileName.toLowerCase().endsWith(".xlsx")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Only .csv and .xlsx files are supported");
        }
        Path temp;
        try {
            temp = Files.createTempFile("batch-import-", "-" + fileName);
            file.transferTo(temp);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to stage upload: " + e.getMessage());
        }

        String submittedBy = authentication != null ? authentication.getName() : "BATCH_IMPORT";
        JobParameters parameters = BulkImportJobConfig.parameters(temp, formId, submittedBy);
        try {
            JobExecution execution = jobLauncher.run(bulkImportJob, parameters);
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("jobName", execution.getJobInstance().getJobName());
            response.put("jobId", execution.getJobInstance().getId());
            response.put("jobExecutionId", execution.getId());
            response.put("status", execution.getStatus().name());
            response.put("message", "Import job submitted; poll /api/batch/import/{jobExecutionId}/status");
            return response;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to start import job: " + e.getMessage());
        }
    }

    @Operation(summary = "Poll the status of a bulk import job")
    @GetMapping("/import/{jobExecutionId}/status")
    public Map<String, Object> status(@PathVariable long jobExecutionId) {
        JobExecution execution = jobExplorer.getJobExecution(jobExecutionId);
        if (execution == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Job execution not found: " + jobExecutionId);
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("jobExecutionId", execution.getId());
        response.put("status", execution.getStatus().name());
        response.put("exitCode", execution.getExitStatus().getExitCode());
        response.put("startTime", execution.getStartTime());
        response.put("endTime", execution.getEndTime());
        Map<String, Object> steps = new LinkedHashMap<>();
        execution.getStepExecutions().forEach(step -> {
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("status", step.getStatus().name());
            summary.put("readCount", step.getReadCount());
            summary.put("writeCount", step.getWriteCount());
            summary.put("skipCount", step.getSkipCount());
            summary.put("commitCount", step.getCommitCount());
            steps.put(step.getStepName(), summary);
        });
        response.put("steps", steps);
        return response;
    }
}
