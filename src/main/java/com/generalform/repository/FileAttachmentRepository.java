package com.generalform.repository;

import com.generalform.entity.FileAttachment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface FileAttachmentRepository extends JpaRepository<FileAttachment, UUID> {
    List<FileAttachment> findBySubmissionId(UUID submissionId);
    void deleteBySubmissionId(UUID submissionId);
}
