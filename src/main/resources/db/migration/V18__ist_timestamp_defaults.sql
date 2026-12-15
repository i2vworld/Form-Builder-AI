DECLARE @targets TABLE (
    schema_nm sysname NOT NULL,
    table_nm sysname NOT NULL,
    column_nm sysname NOT NULL,
    constraint_nm sysname NOT NULL
);

INSERT INTO @targets (schema_nm, table_nm, column_nm, constraint_nm)
VALUES
    (N'dbo', N'audit_trail', N'created_at', N'DF_audit_trail_created_at'),
    (N'dbo', N'Form_Templates', N'created_at', N'DF_Form_Templates_created_at'),
    (N'dbo', N'Form_Templates', N'updated_at', N'DF_Form_Templates_updated_at'),
    (N'dbo', N'Form_Submissions', N'submitted_at', N'DF_Form_Submissions_submitted_at'),
    (N'dbo', N'Form_Export_Configs', N'updated_at', N'DF_Form_Export_Configs_updated_at'),
    (N'dbo', N'File_Attachments', N'uploaded_at', N'DF_File_Attachments_uploaded_at'),
    (N'dbo', N'general_form_user', N'created_at', N'DF_general_form_user_created_at'),
    (N'dbo', N'general_form_user', N'updated_at', N'DF_general_form_user_updated_at'),
    (N'dbo', N'incomplete_email_send_report', N'created_at', N'DF_incomplete_email_send_report_created_at'),
    (N'dbo', N'email_send_report', N'created_at', N'DF_email_send_report_created_at'),
    (N'dbo', N'support_tickets', N'created_at', N'DF_support_tickets_created_at'),
    (N'dbo', N'support_tickets', N'updated_at', N'DF_support_tickets_updated_at'),
    (N'dbo', N'support_ticket_comments', N'created_at', N'DF_support_ticket_comments_created_at'),
    (N'dbo', N'support_ticket_history', N'created_at', N'DF_support_ticket_history_created_at');

DECLARE @schema_nm sysname;
DECLARE @table_nm sysname;
DECLARE @column_nm sysname;
DECLARE @constraint_nm sysname;
DECLARE @object_id int;
DECLARE @sql nvarchar(MAX);

WHILE EXISTS (SELECT 1 FROM @targets)
BEGIN
    SELECT TOP 1
        @schema_nm = schema_nm,
        @table_nm = table_nm,
        @column_nm = column_nm,
        @constraint_nm = constraint_nm
    FROM @targets
    ORDER BY schema_nm, table_nm, column_nm;

    SET @object_id = OBJECT_ID(QUOTENAME(@schema_nm) + N'.' + QUOTENAME(@table_nm), N'U');

    IF @object_id IS NOT NULL
    BEGIN
        SET @sql = N'';

        SELECT @sql = @sql + N'ALTER TABLE ' + QUOTENAME(@schema_nm) + N'.' + QUOTENAME(@table_nm)
            + N' DROP CONSTRAINT ' + QUOTENAME(dc.name) + N';'
        FROM sys.default_constraints dc
        INNER JOIN sys.columns c ON c.default_object_id = dc.object_id
        WHERE c.object_id = @object_id
          AND c.name = @column_nm;

        IF LEN(@sql) > 0
            EXEC sp_executesql @sql;

        IF NOT EXISTS (
            SELECT 1
            FROM sys.default_constraints dc
            WHERE dc.parent_object_id = @object_id
              AND dc.name = @constraint_nm
        )
        BEGIN
            SET @sql = N'ALTER TABLE ' + QUOTENAME(@schema_nm) + N'.' + QUOTENAME(@table_nm)
                + N' ADD CONSTRAINT ' + QUOTENAME(@constraint_nm)
                + N' DEFAULT (CONVERT(datetime2, SYSDATETIMEOFFSET() AT TIME ZONE ''India Standard Time'')) FOR '
                + QUOTENAME(@column_nm) + N';';
            EXEC sp_executesql @sql;
        END
    END

    DELETE FROM @targets
    WHERE schema_nm = @schema_nm
      AND table_nm = @table_nm
      AND column_nm = @column_nm;
END
