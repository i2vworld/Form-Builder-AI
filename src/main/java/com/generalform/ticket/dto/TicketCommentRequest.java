package com.generalform.ticket.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.*;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class TicketCommentRequest {
    @NotBlank
    private String message;
    private boolean internalNote;
    private String authorName;
}
