-- Track incomplete-submission reminder email send results for reporting
IF NOT EXISTS (SELECT * FROM sys.tables WHERE name = 'incomplete_email_send_report' AND schema_id = SCHEMA_ID('dbo'))
BEGIN
    CREATE TABLE dbo.incomplete_email_send_report (
        id UNIQUEIDENTIFIER NOT NULL PRIMARY KEY DEFAULT NEWID(),
        form_id UNIQUEIDENTIFIER NOT NULL,
        mode NVARCHAR(20) NOT NULL,
        total_submissions INT NOT NULL DEFAULT 0,
        incomplete_count INT NOT NULL DEFAULT 0,
        emails_sent INT NOT NULL DEFAULT 0,
        skipped_no_email INT NOT NULL DEFAULT 0,
        failed_count INT NOT NULL DEFAULT 0,
        triggered_by NVARCHAR(255) NULL,
        details_json NVARCHAR(MAX) NULL,
        created_at DATETIME2 NOT NULL DEFAULT SYSUTCDATETIME(),
        CONSTRAINT FK_incomplete_email_send_report_form FOREIGN KEY (form_id) REFERENCES dbo.Form_Templates(id)
    );
    CREATE INDEX IX_incomplete_email_send_report_form_created ON dbo.incomplete_email_send_report(form_id, created_at DESC);
END
