package com.generalform.ticket;

import com.generalform.repository.FormSubmissionRepository;
import com.generalform.repository.FormTemplateRepository;
import com.generalform.security.AppUser;
import com.generalform.security.Role;
import com.generalform.security.UserRepository;
import com.generalform.ticket.dto.TicketCommentRequest;
import com.generalform.ticket.dto.TicketCommentResponse;
import com.generalform.ticket.dto.TicketResponse;
import com.generalform.ticket.sla.TicketSlaCalculator;
import com.generalform.ticket.sla.TicketSlaPolicyParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketServiceAccessTest {

    @Mock private TicketRepository ticketRepository;
    @Mock private TicketCommentRepository commentRepository;
    @Mock private TicketHistoryRepository historyRepository;
    @Mock private FormTemplateRepository formTemplateRepository;
    @Mock private FormSubmissionRepository submissionRepository;
    @Mock private UserRepository userRepository;
    @Mock private TicketSlaPolicyParser slaPolicyParser;
    @Mock private TicketSlaCalculator slaCalculator;
    @InjectMocks private TicketService service;

    private AppUser employee;
    private AppUser supportStaff;
    private Ticket ticket;

    @BeforeEach
    void setUp() {
        employee = AppUser.builder()
            .id(UUID.randomUUID())
            .username("employee")
            .email("employee@i2vworld.com")
            .fullName("Employee One")
            .passwordHash("x")
            .role(Role.VIEWER)
            .build();
        supportStaff = AppUser.builder()
            .id(UUID.randomUUID())
            .username("hr@i2vworld.com")
            .email("hr@i2vworld.com")
            .fullName("HR Support")
            .passwordHash("x")
            .role(Role.ADMIN)
            .build();
        ticket = Ticket.builder()
            .id(UUID.randomUUID())
            .ticketNumber("TKT-TEST")
            .formTemplateId(UUID.randomUUID())
            .title("Test ticket")
            .requesterName("Employee One")
            .requesterEmail("employee@i2vworld.com")
            .status(TicketStatus.OPEN)
            .priority(TicketPriority.MEDIUM)
            .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticate(AppUser user) {
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private TicketComment comment(boolean internalNote) {
        return TicketComment.builder()
            .id(UUID.randomUUID())
            .ticketId(ticket.getId())
            .author("ANONYMOUS")
            .message(internalNote ? "private" : "public")
            .internalNote(internalNote)
            .build();
    }

    @Test
    void anonymousRequestsKeepOpenModeBehavior() {
        when(ticketRepository.findById(ticket.getId())).thenReturn(Optional.of(ticket));
        when(commentRepository.findByTicketIdOrderByCreatedAtAsc(ticket.getId()))
            .thenReturn(List.of(comment(true), comment(false)));

        assertEquals(2, service.comments(ticket.getId()).size());
    }

    @Test
    void requesterOnlySeesPublicComments() {
        authenticate(employee);
        when(ticketRepository.findById(ticket.getId())).thenReturn(Optional.of(ticket));
        when(commentRepository.findByTicketIdOrderByCreatedAtAsc(ticket.getId()))
            .thenReturn(List.of(comment(true), comment(false)));

        List<TicketCommentResponse> result = service.comments(ticket.getId());

        assertEquals(1, result.size());
        assertFalse(result.get(0).isInternalNote());
    }

    @Test
    void requesterInternalNoteFlagIsForcedToPublic() {
        authenticate(employee);
        when(ticketRepository.findById(ticket.getId())).thenReturn(Optional.of(ticket));
        when(formTemplateRepository.findById(ticket.getFormTemplateId())).thenReturn(Optional.empty());
        when(commentRepository.save(any(TicketComment.class))).thenAnswer((invocation) -> invocation.getArgument(0));

        TicketCommentResponse response = service.addComment(ticket.getId(),
            TicketCommentRequest.builder().message("hello").internalNote(true).build());

        assertFalse(response.isInternalNote());
    }

    @Test
    void supportStaffCanKeepInternalNoteFlag() {
        authenticate(supportStaff);
        when(ticketRepository.findById(ticket.getId())).thenReturn(Optional.of(ticket));
        when(formTemplateRepository.findById(ticket.getFormTemplateId())).thenReturn(Optional.empty());
        when(commentRepository.save(any(TicketComment.class))).thenAnswer((invocation) -> invocation.getArgument(0));

        TicketCommentResponse response = service.addComment(ticket.getId(),
            TicketCommentRequest.builder().message("hello").internalNote(true).build());

        assertTrue(response.isInternalNote());
    }

    @Test
    void requesterCannotReassignTicket() {
        authenticate(employee);
        assertThrows(AccessDeniedException.class, () -> service.assign(ticket.getId(), "someone"));
    }

    @Test
    void requesterCannotApplySla() {
        authenticate(employee);
        assertThrows(AccessDeniedException.class, () -> service.applySla(ticket.getId()));
    }

    @Test
    void requesterCanReopenOwnResolvedTicket() {
        authenticate(employee);
        ticket.setStatus(TicketStatus.RESOLVED);
        when(ticketRepository.findById(ticket.getId())).thenReturn(Optional.of(ticket));
        when(formTemplateRepository.findById(ticket.getFormTemplateId())).thenReturn(Optional.empty());
        when(ticketRepository.save(ticket)).thenReturn(ticket);

        TicketResponse response = service.changeStatus(ticket.getId(), TicketStatus.OPEN);

        assertEquals(TicketStatus.OPEN, response.getStatus());
    }

    @Test
    void requesterCannotMoveOwnTicketToInProgress() {
        authenticate(employee);
        when(ticketRepository.findById(ticket.getId())).thenReturn(Optional.of(ticket));

        assertThrows(AccessDeniedException.class, () -> service.changeStatus(ticket.getId(), TicketStatus.IN_PROGRESS));
    }

    @Test
    void requesterCannotReadAnotherUsersTicket() {
        authenticate(employee);
        Ticket other = Ticket.builder()
            .id(UUID.randomUUID())
            .ticketNumber("TKT-OTHER")
            .formTemplateId(UUID.randomUUID())
            .title("Other")
            .requesterName("Someone Else")
            .requesterEmail("someone.else@i2vworld.com")
            .build();
        when(ticketRepository.findById(other.getId())).thenReturn(Optional.of(other));

        assertThrows(AccessDeniedException.class, () -> service.get(other.getId()));
    }

    @Test
    void listIsScopedToRequestersOwnTickets() {
        authenticate(employee);
        Ticket other = Ticket.builder()
            .id(UUID.randomUUID())
            .ticketNumber("TKT-OTHER")
            .formTemplateId(UUID.randomUUID())
            .title("Other")
            .requesterName("Someone Else")
            .requesterEmail("someone.else@i2vworld.com")
            .build();
        when(ticketRepository.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(ticket, other));
        when(formTemplateRepository.findById(any())).thenReturn(Optional.empty());

        List<TicketResponse> result = service.list(null, null, null, null, null, null);

        assertEquals(1, result.size());
        assertEquals(ticket.getId(), result.get(0).getId());
    }

    @Test
    void assignmentToUnknownUserIsRejected() {
        authenticate(supportStaff);
        when(ticketRepository.findById(ticket.getId())).thenReturn(Optional.of(ticket));
        when(userRepository.existsByUsername("ghost")).thenReturn(false);
        when(userRepository.existsByEmail("ghost")).thenReturn(false);

        assertThrows(ResponseStatusException.class, () -> service.assign(ticket.getId(), "ghost"));
    }

    @Test
    void assignmentToKnownUserSucceeds() {
        authenticate(supportStaff);
        when(ticketRepository.findById(ticket.getId())).thenReturn(Optional.of(ticket));
        when(userRepository.existsByUsername("hr@i2vworld.com")).thenReturn(true);
        when(ticketRepository.save(ticket)).thenReturn(ticket);
        when(formTemplateRepository.findById(ticket.getFormTemplateId())).thenReturn(Optional.empty());

        TicketResponse response = service.assign(ticket.getId(), "hr@i2vworld.com");

        assertEquals("hr@i2vworld.com", response.getAssignedTo());
    }

    @Test
    void anonymousPublicCommentRecordsClaimedAuthorInHistory() {
        when(ticketRepository.findById(ticket.getId())).thenReturn(Optional.of(ticket));
        when(formTemplateRepository.findById(ticket.getFormTemplateId())).thenReturn(Optional.empty());
        when(commentRepository.save(any(TicketComment.class))).thenAnswer((invocation) -> invocation.getArgument(0));

        service.addComment(ticket.getId(),
            TicketCommentRequest.builder().message("hi").authorName("Employee One").build());

        ArgumentCaptor<TicketHistory> captor = ArgumentCaptor.forClass(TicketHistory.class);
        verify(historyRepository).save(captor.capture());
        assertEquals("Employee One", captor.getValue().getActor());
    }

    @Test
    void historyHidesInternalEventsFromRequesters() {
        authenticate(employee);
        when(ticketRepository.findById(ticket.getId())).thenReturn(Optional.of(ticket));
        when(historyRepository.findByTicketIdOrderByCreatedAtAsc(ticket.getId())).thenReturn(List.of(
            TicketHistory.builder().id(UUID.randomUUID()).ticketId(ticket.getId()).actor("a").action("CREATED").build(),
            TicketHistory.builder().id(UUID.randomUUID()).ticketId(ticket.getId()).actor("a").action("ASSIGNMENT_CHANGED").build(),
            TicketHistory.builder().id(UUID.randomUUID()).ticketId(ticket.getId()).actor("a").action("ESCALATED").build(),
            TicketHistory.builder().id(UUID.randomUUID()).ticketId(ticket.getId()).actor("a").action("SLA_PAUSED").build()));

        assertEquals(2, service.history(ticket.getId()).size());
    }
}
