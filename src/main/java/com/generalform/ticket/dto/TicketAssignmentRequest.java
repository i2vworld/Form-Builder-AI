package com.generalform.ticket.dto;

import lombok.*;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class TicketAssignmentRequest {
    private String assignedTo;
}
