-- SLA fields for support tickets (idempotent, dbo.support_tickets only)
IF COL_LENGTH(N'dbo.support_tickets', N'first_response_due_at') IS NULL
    ALTER TABLE dbo.support_tickets ADD first_response_due_at DATETIME2 NULL;
IF COL_LENGTH(N'dbo.support_tickets', N'resolution_due_at') IS NULL
    ALTER TABLE dbo.support_tickets ADD resolution_due_at DATETIME2 NULL;
IF COL_LENGTH(N'dbo.support_tickets', N'first_responded_at') IS NULL
    ALTER TABLE dbo.support_tickets ADD first_responded_at DATETIME2 NULL;
IF COL_LENGTH(N'dbo.support_tickets', N'sla_paused_at') IS NULL
    ALTER TABLE dbo.support_tickets ADD sla_paused_at DATETIME2 NULL;
IF COL_LENGTH(N'dbo.support_tickets', N'sla_paused_minutes') IS NULL
BEGIN
    ALTER TABLE dbo.support_tickets ADD sla_paused_minutes INT NOT NULL CONSTRAINT DF_support_tickets_sla_paused_minutes DEFAULT 0;
END
IF COL_LENGTH(N'dbo.support_tickets', N'sla_breached_at') IS NULL
    ALTER TABLE dbo.support_tickets ADD sla_breached_at DATETIME2 NULL;
IF COL_LENGTH(N'dbo.support_tickets', N'sla_first_response_breached') IS NULL
BEGIN
    ALTER TABLE dbo.support_tickets ADD sla_first_response_breached BIT NOT NULL CONSTRAINT DF_support_tickets_sla_fr_breached DEFAULT 0;
END
IF COL_LENGTH(N'dbo.support_tickets', N'sla_resolution_breached') IS NULL
BEGIN
    ALTER TABLE dbo.support_tickets ADD sla_resolution_breached BIT NOT NULL CONSTRAINT DF_support_tickets_sla_res_breached DEFAULT 0;
END
GO

IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'IX_support_tickets_sla_first_response_due' AND object_id = OBJECT_ID(N'dbo.support_tickets'))
    EXEC(N'CREATE INDEX IX_support_tickets_sla_first_response_due ON dbo.support_tickets (first_response_due_at) WHERE first_response_due_at IS NOT NULL');
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'IX_support_tickets_sla_resolution_due' AND object_id = OBJECT_ID(N'dbo.support_tickets'))
    EXEC(N'CREATE INDEX IX_support_tickets_sla_resolution_due ON dbo.support_tickets (resolution_due_at) WHERE resolution_due_at IS NOT NULL');
