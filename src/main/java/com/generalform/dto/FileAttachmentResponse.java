package com.generalform.dto;

import lombok.*;

import java.time.LocalDateTime;
import java.util.UUID;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class FileAttachmentResponse {
    private UUID id;
    private UUID submissionId;
    private String fileName;
    private String fieldName;
    private String blobUrl;
    private Long fileSize;
    private String mimeType;
    private LocalDateTime uploadedAt;
}
