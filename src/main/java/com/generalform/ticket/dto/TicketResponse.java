package com.generalform.ticket.dto;

import com.generalform.ticket.TicketPriority;
import com.generalform.ticket.TicketStatus;
import lombok.*;

import java.time.LocalDateTime;
import java.util.UUID;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class TicketResponse {
    private UUID id;
    private String ticketNumber;
    private UUID formTemplateId;
    private UUID submissionId;
    private String title;
    private String description;
    private String category;
    private TicketPriority priority;
    private TicketStatus status;
    private String requesterName;
    private String requesterEmail;
    private String assignedTo;
    private String createdBy;
    private LocalDateTime dueAt;
    private LocalDateTime resolvedAt;
    private LocalDateTime closedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
