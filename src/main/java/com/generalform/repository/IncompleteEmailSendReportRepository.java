package com.generalform.repository;

import com.generalform.entity.IncompleteEmailSendReport;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface IncompleteEmailSendReportRepository extends JpaRepository<IncompleteEmailSendReport, UUID> {
    List<IncompleteEmailSendReport> findByFormIdOrderByCreatedAtDesc(UUID formId);
}
