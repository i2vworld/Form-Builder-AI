package com.generalform.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "email_send_report", schema = "dbo")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EmailSendReport {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "report_type", nullable = false, length = 20)
    private String reportType;

    @Column(name = "total_rows", nullable = false)
    private int totalRows;

    @Column(name = "emails_sent", nullable = false)
    private int emailsSent;

    @Column(name = "failed_count", nullable = false)
    private int failedCount;

    @Column(name = "skipped_no_email", nullable = false)
    private int skippedNoEmail;

    @Column(name = "files_attached_count", nullable = false)
    private int filesAttachedCount;

    @Column(name = "details_json", nullable = false, columnDefinition = "NVARCHAR(MAX)")
    private String detailsJson;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
