package com.generalform.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "File_Attachments")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class FileAttachment {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "submission_id", nullable = false)
    private UUID submissionId;

    @Column(name = "file_name", nullable = false)
    private String fileName;

    @Column(name = "field_name")
    private String fieldName;

    @Column(name = "blob_url", nullable = false, columnDefinition = "NVARCHAR(MAX)")
    private String blobUrl;

    @Column(name = "file_size")
    private Long fileSize;

    @Column(name = "mime_type")
    private String mimeType;

    @Column(name = "uploaded_at", nullable = false, updatable = false)
    private LocalDateTime uploadedAt;

    @PrePersist
    protected void onCreate() {
        uploadedAt = LocalDateTime.now();
    }
}
