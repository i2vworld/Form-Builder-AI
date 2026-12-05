-- Application users for JWT-based access control.
-- Table is prefixed with the application name because i2v_db is shared with
-- other applications that already own a table called app_user.
CREATE TABLE dbo.general_form_user (
    id            UNIQUEIDENTIFIER NOT NULL PRIMARY KEY DEFAULT NEWID(),
    username      NVARCHAR(100)    NOT NULL,
    email         NVARCHAR(255)    NOT NULL,
    password_hash NVARCHAR(255)    NOT NULL,
    full_name     NVARCHAR(255)    NULL,
    role          NVARCHAR(50)     NOT NULL,
    enabled       BIT              NOT NULL DEFAULT 1,
    created_at    DATETIME2        NOT NULL,
    updated_at    DATETIME2        NULL
);
CREATE UNIQUE INDEX UX_general_form_user_username ON dbo.general_form_user (username);
CREATE UNIQUE INDEX UX_general_form_user_email ON dbo.general_form_user (email);
