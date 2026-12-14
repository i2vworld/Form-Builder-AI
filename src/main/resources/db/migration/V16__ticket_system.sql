CREATE TABLE dbo.tickets (
    id                UNIQUEIDENTIFIER NOT NULL PRIMARY KEY,
    ticket_number     NVARCHAR(32)     NOT NULL,
    form_template_id  UNIQUEIDENTIFIER NOT NULL,
    submission_id     UNIQUEIDENTIFIER NULL,
    title             NVARCHAR(255)    NOT NULL,
    description       NVARCHAR(MAX)   NULL,
    category          NVARCHAR(100)   NULL,
    priority          NVARCHAR(20)    NOT NULL CONSTRAINT DF_tickets_priority DEFAULT N'MEDIUM',
    status            NVARCHAR(20)    NOT NULL CONSTRAINT DF_tickets_status DEFAULT N'NEW',
    requester_name    NVARCHAR(255)   NULL,
    requester_email   NVARCHAR(255)   NULL,
    assigned_to       NVARCHAR(255)   NULL,
    created_by        NVARCHAR(255)   NULL,
    due_at            DATETIME2       NULL,
    resolved_at       DATETIME2       NULL,
    closed_at         DATETIME2       NULL,
    created_at        DATETIME2       NOT NULL,
    updated_at        DATETIME2       NOT NULL,
    CONSTRAINT UQ_tickets_ticket_number UNIQUE (ticket_number),
    CONSTRAINT CK_tickets_priority CHECK (priority IN (N'LOW', N'MEDIUM', N'HIGH', N'URGENT')),
    CONSTRAINT CK_tickets_status CHECK (status IN (N'NEW', N'OPEN', N'IN_PROGRESS', N'WAITING', N'RESOLVED', N'CLOSED')),
    CONSTRAINT FK_tickets_form_template FOREIGN KEY (form_template_id) REFERENCES dbo.Form_Templates(id),
    CONSTRAINT FK_tickets_submission FOREIGN KEY (submission_id) REFERENCES dbo.Form_Submissions(id)
);

CREATE INDEX IX_tickets_form_template ON dbo.tickets (form_template_id, created_at DESC);
CREATE INDEX IX_tickets_submission ON dbo.tickets (submission_id, created_at DESC);
CREATE INDEX IX_tickets_status_priority ON dbo.tickets (status, priority, updated_at DESC);
CREATE INDEX IX_tickets_assigned_to ON dbo.tickets (assigned_to, status);

CREATE TABLE dbo.ticket_comments (
    id            UNIQUEIDENTIFIER NOT NULL PRIMARY KEY,
    ticket_id     UNIQUEIDENTIFIER NOT NULL,
    author        NVARCHAR(255)    NOT NULL,
    message       NVARCHAR(MAX)   NOT NULL,
    internal_note BIT              NOT NULL CONSTRAINT DF_ticket_comments_internal DEFAULT 0,
    created_at    DATETIME2        NOT NULL,
    CONSTRAINT FK_ticket_comments_ticket FOREIGN KEY (ticket_id) REFERENCES dbo.tickets(id) ON DELETE CASCADE
);

CREATE INDEX IX_ticket_comments_ticket ON dbo.ticket_comments (ticket_id, created_at ASC);

CREATE TABLE dbo.ticket_history (
    id          UNIQUEIDENTIFIER NOT NULL PRIMARY KEY,
    ticket_id   UNIQUEIDENTIFIER NOT NULL,
    actor       NVARCHAR(255)    NOT NULL,
    action      NVARCHAR(100)    NOT NULL,
    field_name  NVARCHAR(100)    NULL,
    old_value   NVARCHAR(MAX)   NULL,
    new_value   NVARCHAR(MAX)   NULL,
    created_at  DATETIME2        NOT NULL,
    CONSTRAINT FK_ticket_history_ticket FOREIGN KEY (ticket_id) REFERENCES dbo.tickets(id) ON DELETE CASCADE
);

CREATE INDEX IX_ticket_history_ticket ON dbo.ticket_history (ticket_id, created_at ASC);
