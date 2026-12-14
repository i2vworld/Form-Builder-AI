package com.generalform.ticket;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface TicketRepository extends JpaRepository<Ticket, UUID> {
    List<Ticket> findAllByOrderByCreatedAtDesc();
    List<Ticket> findByFormTemplateIdOrderByCreatedAtDesc(UUID formTemplateId);
    List<Ticket> findBySubmissionIdOrderByCreatedAtDesc(UUID submissionId);
    boolean existsBySubmissionId(UUID submissionId);
    void deleteBySubmissionId(UUID submissionId);
    void deleteByFormTemplateId(UUID formTemplateId);
}
