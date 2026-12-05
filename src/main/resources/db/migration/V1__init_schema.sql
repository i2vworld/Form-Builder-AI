-- General Form schema baseline (mirrors existing Hibernate-created schema for fresh installs)
IF OBJECT_ID(N'dbo.Form_Templates', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.Form_Templates (
        id          UNIQUEIDENTIFIER NOT NULL PRIMARY KEY,
        name        NVARCHAR(255)    NOT NULL,
        description NVARCHAR(MAX)    NULL,
        schema_json NVARCHAR(MAX)    NULL,
        created_at  DATETIME2        NOT NULL,
        updated_at  DATETIME2        NULL,
        is_active   BIT              NOT NULL
    );
END;

IF OBJECT_ID(N'dbo.Form_Submissions', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.Form_Submissions (
        id                UNIQUEIDENTIFIER NOT NULL PRIMARY KEY,
        form_template_id  UNIQUEIDENTIFIER NOT NULL,
        submission_data   NVARCHAR(MAX)    NULL,
        submitted_at      DATETIME2        NOT NULL,
        submitted_by      NVARCHAR(255)    NULL
    );
    CREATE INDEX IX_Form_Submissions_FormTemplate ON dbo.Form_Submissions (form_template_id);
END;

IF OBJECT_ID(N'dbo.Form_Export_Configs', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.Form_Export_Configs (
        id               UNIQUEIDENTIFIER NOT NULL PRIMARY KEY,
        form_template_id UNIQUEIDENTIFIER NOT NULL,
        columns_json     NVARCHAR(MAX)    NULL,
        updated_at       DATETIME2        NULL,
        CONSTRAINT UQ_Form_Export_Configs_Form UNIQUE (form_template_id)
    );
END;

IF OBJECT_ID(N'dbo.File_Attachments', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.File_Attachments (
        id            UNIQUEIDENTIFIER NOT NULL PRIMARY KEY,
        submission_id UNIQUEIDENTIFIER NOT NULL,
        file_name     NVARCHAR(255)    NOT NULL,
        blob_url      NVARCHAR(MAX)    NOT NULL,
        file_size     BIGINT           NULL,
        mime_type     NVARCHAR(255)    NULL,
        uploaded_at   DATETIME2        NOT NULL
    );
    CREATE INDEX IX_File_Attachments_Submission ON dbo.File_Attachments (submission_id);
END;
