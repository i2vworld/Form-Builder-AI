package com.generalform.ticket.dto;

import com.generalform.ticket.TicketPriority;
import com.generalform.ticket.TicketStatus;
import com.generalform.ticket.sla.SlaState;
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
    private LocalDateTime firstResponseDueAt;
    private LocalDateTime firstRespondedAt;
    private LocalDateTime resolutionDueAt;
    private LocalDateTime resolvedAt;
    private LocalDateTime closedAt;
    private boolean slaConfigured;
    private boolean slaEnabled;
    private SlaState slaStatus;
    private SlaState firstResponseSlaStatus;
    private SlaState resolutionSlaStatus;
    private Long firstResponseRemainingMinutes;
    private Long resolutionRemainingMinutes;
    private boolean slaPaused;
    private Integer slaPausedMinutes;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
