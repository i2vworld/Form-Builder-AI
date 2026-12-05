IF COL_LENGTH('dbo.File_Attachments', 'field_name') IS NULL
BEGIN
    ALTER TABLE dbo.File_Attachments ADD field_name NVARCHAR(255) NULL;
END
