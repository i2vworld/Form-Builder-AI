package com.generalform.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "incomplete_email_send_report", schema = "dbo")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class IncompleteEmailSendReport {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "form_id", nullable = false)
    private UUID formId;

    @Column(name = "mode", nullable = false, length = 20)
    private String mode;

    @Column(name = "total_submissions", nullable = false)
    private int totalSubmissions;

    @Column(name = "incomplete_count", nullable = false)
    private int incompleteCount;

    @Column(name = "emails_sent", nullable = false)
    private int emailsSent;

    @Column(name = "skipped_no_email", nullable = false)
    private int skippedNoEmail;

    @Column(name = "failed_count", nullable = false)
    private int failedCount;

    @Column(name = "triggered_by", length = 255)
    private String triggeredBy;

    @Column(name = "details_json", columnDefinition = "NVARCHAR(MAX)")
    private String detailsJson;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
