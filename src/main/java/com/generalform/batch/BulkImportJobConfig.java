package com.generalform.batch;

import com.generalform.entity.FormSubmission;
import com.generalform.repository.FormSubmissionRepository;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.batch.core.launch.support.TaskExecutorJobLauncher;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.item.ItemProcessor;
import org.springframework.batch.item.ItemStreamReader;
import org.springframework.batch.item.ItemWriter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;

import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

/**
 * Enterprise bulk import: chunk-oriented Spring Batch job (500 rows/chunk)
 * reading CSV/XLSX into FormSubmission records with restartable job parameters.
 */
@Configuration
public class BulkImportJobConfig {

    public static final String JOB_NAME = "bulkSubmissionImport";

    @Bean
    public Job bulkImportJob(JobRepository jobRepository, Step step) {
        return new JobBuilder(JOB_NAME, jobRepository)
                .start(step)
                .build();
    }

    @Bean
    public Step bulkImportStep(JobRepository jobRepository,
                               PlatformTransactionManager transactionManager,
                               ItemStreamReader<Map<String, String>> reader,
                               ItemProcessor<Map<String, String>, FormSubmission> processor,
                               ItemWriter<FormSubmission> writer) {
        return new StepBuilder("bulkImportStep", jobRepository)
                .<Map<String, String>, FormSubmission>chunk(500, transactionManager)
                .reader(reader)
                .processor(processor)
                .writer(writer)
                .build();
    }

    @Bean
    public ItemWriter<FormSubmission> bulkImportWriter(FormSubmissionRepository repository) {
        return chunk -> repository.saveAll(chunk.getItems());
    }

    @Bean
    public JobLauncher asyncJobLauncher(JobRepository jobRepository) {
        TaskExecutorJobLauncher launcher = new TaskExecutorJobLauncher();
        launcher.setJobRepository(jobRepository);
        launcher.setTaskExecutor(new SimpleAsyncTaskExecutor("batch-"));
        return launcher;
    }

    public static JobParameters parameters(Path file, UUID formId, String submittedBy) {
        return new JobParametersBuilder()
                .addString("inputFile", file.toString())
                .addString("formId", formId.toString())
                .addString("submittedBy", submittedBy)
                .addLong("runId", System.currentTimeMillis())
                .toJobParameters();
    }
}
