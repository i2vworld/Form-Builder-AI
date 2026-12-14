-- Support ticket system (namespaced to avoid conflict with legacy dbo.tickets table)
IF OBJECT_ID(N'dbo.support_tickets', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.support_tickets (
        id                UNIQUEIDENTIFIER NOT NULL PRIMARY KEY,
        ticket_number     NVARCHAR(32)     NOT NULL,
        form_template_id  UNIQUEIDENTIFIER NOT NULL,
        submission_id     UNIQUEIDENTIFIER NULL,
        title             NVARCHAR(255)    NOT NULL,
        description       NVARCHAR(MAX)   NULL,
        category          NVARCHAR(100)   NULL,
        priority          NVARCHAR(20)    NOT NULL CONSTRAINT DF_support_tickets_priority DEFAULT N'MEDIUM',
        status            NVARCHAR(20)    NOT NULL CONSTRAINT DF_support_tickets_status DEFAULT N'NEW',
        requester_name    NVARCHAR(255)   NULL,
        requester_email   NVARCHAR(255)   NULL,
        assigned_to       NVARCHAR(255)   NULL,
        created_by        NVARCHAR(255)   NULL,
        due_at            DATETIME2       NULL,
        resolved_at       DATETIME2       NULL,
        closed_at         DATETIME2       NULL,
        created_at        DATETIME2       NOT NULL,
        updated_at        DATETIME2       NOT NULL,
        CONSTRAINT UQ_support_tickets_ticket_number UNIQUE (ticket_number),
        CONSTRAINT CK_support_tickets_priority CHECK (priority IN (N'LOW', N'MEDIUM', N'HIGH', N'URGENT')),
        CONSTRAINT CK_support_tickets_status CHECK (status IN (N'NEW', N'OPEN', N'IN_PROGRESS', N'WAITING', N'RESOLVED', N'CLOSED')),
        CONSTRAINT FK_support_tickets_form_template FOREIGN KEY (form_template_id) REFERENCES dbo.Form_Templates(id),
        CONSTRAINT FK_support_tickets_submission FOREIGN KEY (submission_id) REFERENCES dbo.Form_Submissions(id)
    );
END;

IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'IX_support_tickets_form_template' AND object_id = OBJECT_ID(N'dbo.support_tickets'))
    CREATE INDEX IX_support_tickets_form_template ON dbo.support_tickets (form_template_id, created_at DESC);
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'IX_support_tickets_submission' AND object_id = OBJECT_ID(N'dbo.support_tickets'))
    CREATE INDEX IX_support_tickets_submission ON dbo.support_tickets (submission_id, created_at DESC);
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'IX_support_tickets_status_priority' AND object_id = OBJECT_ID(N'dbo.support_tickets'))
    CREATE INDEX IX_support_tickets_status_priority ON dbo.support_tickets (status, priority, updated_at DESC);
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'IX_support_tickets_assigned_to' AND object_id = OBJECT_ID(N'dbo.support_tickets'))
    CREATE INDEX IX_support_tickets_assigned_to ON dbo.support_tickets (assigned_to, status);

IF OBJECT_ID(N'dbo.support_ticket_comments', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.support_ticket_comments (
        id            UNIQUEIDENTIFIER NOT NULL PRIMARY KEY,
        ticket_id     UNIQUEIDENTIFIER NOT NULL,
        author        NVARCHAR(255)    NOT NULL,
        message       NVARCHAR(MAX)   NOT NULL,
        internal_note BIT              NOT NULL CONSTRAINT DF_support_ticket_comments_internal DEFAULT 0,
        created_at    DATETIME2        NOT NULL,
        CONSTRAINT FK_support_ticket_comments_ticket FOREIGN KEY (ticket_id) REFERENCES dbo.support_tickets(id) ON DELETE CASCADE
    );
END;

IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'IX_support_ticket_comments_ticket' AND object_id = OBJECT_ID(N'dbo.support_ticket_comments'))
    CREATE INDEX IX_support_ticket_comments_ticket ON dbo.support_ticket_comments (ticket_id, created_at ASC);

IF OBJECT_ID(N'dbo.support_ticket_history', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.support_ticket_history (
        id          UNIQUEIDENTIFIER NOT NULL PRIMARY KEY,
        ticket_id   UNIQUEIDENTIFIER NOT NULL,
        actor       NVARCHAR(255)    NOT NULL,
        action      NVARCHAR(100)    NOT NULL,
        field_name  NVARCHAR(100)    NULL,
        old_value   NVARCHAR(MAX)   NULL,
        new_value   NVARCHAR(MAX)   NULL,
        created_at  DATETIME2        NOT NULL,
        CONSTRAINT FK_support_ticket_history_ticket FOREIGN KEY (ticket_id) REFERENCES dbo.support_tickets(id) ON DELETE CASCADE
    );
END;

IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'IX_support_ticket_history_ticket' AND object_id = OBJECT_ID(N'dbo.support_ticket_history'))
    CREATE INDEX IX_support_ticket_history_ticket ON dbo.support_ticket_history (ticket_id, created_at ASC);