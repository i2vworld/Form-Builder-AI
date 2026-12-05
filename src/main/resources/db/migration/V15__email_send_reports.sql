IF NOT EXISTS (SELECT * FROM sys.tables WHERE name = 'email_send_report' AND schema_id = SCHEMA_ID('dbo'))
BEGIN
    CREATE TABLE dbo.email_send_report (
        id UNIQUEIDENTIFIER NOT NULL PRIMARY KEY DEFAULT NEWID(),
        report_type NVARCHAR(20) NOT NULL,
        total_rows INT NOT NULL DEFAULT 0,
        emails_sent INT NOT NULL DEFAULT 0,
        failed_count INT NOT NULL DEFAULT 0,
        skipped_no_email INT NOT NULL DEFAULT 0,
        files_attached_count INT NOT NULL DEFAULT 0,
        details_json NVARCHAR(MAX) NOT NULL,
        created_at DATETIME2 NOT NULL DEFAULT SYSUTCDATETIME()
    );

    CREATE INDEX IX_email_send_report_type_created
        ON dbo.email_send_report(report_type, created_at DESC);
END
