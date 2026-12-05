package com.generalform.repository;

import com.generalform.entity.FormSubmission;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface FormSubmissionRepository extends JpaRepository<FormSubmission, UUID> {
    List<FormSubmission> findByFormTemplateIdOrderBySubmittedAtDesc(UUID formTemplateId);

    List<FormSubmission> findByFormTemplateIdAndSubmittedBy(UUID formTemplateId, String submittedBy);

    List<FormSubmission> findBySubmittedAtBefore(LocalDateTime cutoff);

    Optional<FormSubmission> findByIdAndFormTemplateId(UUID id, UUID formTemplateId);

    void deleteByFormTemplateId(UUID formTemplateId);

    void deleteByIdAndFormTemplateId(UUID id, UUID formTemplateId);
}
