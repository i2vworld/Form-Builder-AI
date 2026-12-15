package com.generalform.ticket.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.*;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class TicketEscalationRequest {
    @NotBlank
    private String assignedTo;
    private String reason;
}
