package com.generalform.ticket.dto;

import com.generalform.ticket.TicketStatus;
import jakarta.validation.constraints.NotNull;
import lombok.*;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class TicketStatusRequest {
    @NotNull
    private TicketStatus status;
}
