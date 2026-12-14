package com.generalform.ticket.dto;

import lombok.*;

import java.time.LocalDateTime;
import java.util.UUID;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class TicketCommentResponse {
    private UUID id;
    private UUID ticketId;
    private String author;
    private String message;
    private boolean internalNote;
    private LocalDateTime createdAt;
}
