IF COL_LENGTH('dbo.File_Attachments', 'blob_url') IS NOT NULL
BEGIN
    ALTER TABLE dbo.File_Attachments ALTER COLUMN blob_url NVARCHAR(MAX) NOT NULL;
END
