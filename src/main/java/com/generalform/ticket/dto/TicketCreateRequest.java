package com.generalform.ticket.dto;

import com.generalform.ticket.TicketPriority;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.*;

import java.time.LocalDateTime;
import java.util.UUID;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class TicketCreateRequest {
    @NotNull
    private UUID formTemplateId;
    private UUID submissionId;
    @NotBlank
    private String title;
    private String description;
    private String category;
    private TicketPriority priority;
    private String requesterName;
    @Email
    private String requesterEmail;
    private LocalDateTime dueAt;
}
