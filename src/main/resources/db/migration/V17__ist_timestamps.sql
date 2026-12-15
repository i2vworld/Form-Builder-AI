DECLARE @sql nvarchar(MAX);

IF OBJECT_ID(N'dbo.incomplete_email_send_report', N'U') IS NOT NULL
BEGIN
    SET @sql = N'';

    SELECT @sql = @sql + N'ALTER TABLE dbo.incomplete_email_send_report DROP CONSTRAINT ' + QUOTENAME(dc.name) + N';'
    FROM sys.default_constraints dc
    INNER JOIN sys.columns c ON c.default_object_id = dc.object_id
    WHERE c.object_id = OBJECT_ID(N'dbo.incomplete_email_send_report', N'U')
      AND c.name = N'created_at';

    IF LEN(@sql) > 0
        EXEC sp_executesql @sql;

    IF NOT EXISTS (SELECT 1 FROM sys.objects WHERE name = N'DF_incomplete_email_send_report_created_at' AND type = N'D')
    BEGIN
        ALTER TABLE dbo.incomplete_email_send_report
            ADD CONSTRAINT DF_incomplete_email_send_report_created_at
            DEFAULT (CONVERT(datetime2, SYSDATETIMEOFFSET() AT TIME ZONE 'India Standard Time')) FOR created_at;
    END
END;

IF OBJECT_ID(N'dbo.email_send_report', N'U') IS NOT NULL
BEGIN
    SET @sql = N'';

    SELECT @sql = @sql + N'ALTER TABLE dbo.email_send_report DROP CONSTRAINT ' + QUOTENAME(dc.name) + N';'
    FROM sys.default_constraints dc
    INNER JOIN sys.columns c ON c.default_object_id = dc.object_id
    WHERE c.object_id = OBJECT_ID(N'dbo.email_send_report', N'U')
      AND c.name = N'created_at';

    IF LEN(@sql) > 0
        EXEC sp_executesql @sql;

    IF NOT EXISTS (SELECT 1 FROM sys.objects WHERE name = N'DF_email_send_report_created_at' AND type = N'D')
    BEGIN
        ALTER TABLE dbo.email_send_report
            ADD CONSTRAINT DF_email_send_report_created_at
            DEFAULT (CONVERT(datetime2, SYSDATETIMEOFFSET() AT TIME ZONE 'India Standard Time')) FOR created_at;
    END
END;
