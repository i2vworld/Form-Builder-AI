package com.generalform.ticket.dto;

import com.generalform.ticket.TicketPriority;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.*;

import java.time.LocalDateTime;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class TicketUpdateRequest {
    @NotBlank
    private String title;
    private String description;
    private String category;
    private TicketPriority priority;
    @Email
    private String requesterEmail;
    private String requesterName;
    private LocalDateTime dueAt;
}
