-- SOX-compliant immutable audit trail with SHA-256 hash chaining (tamper-evidence)
CREATE TABLE dbo.audit_trail (
    id            UNIQUEIDENTIFIER NOT NULL PRIMARY KEY DEFAULT NEWID(),
    entry_index   BIGINT           NOT NULL,
    actor         NVARCHAR(255)    NOT NULL,
    action        NVARCHAR(100)    NOT NULL,
    resource      NVARCHAR(255)    NULL,
    resource_id   NVARCHAR(100)    NULL,
    detail        NVARCHAR(MAX)    NULL,
    ip_address    NVARCHAR(64)     NULL,
    previous_hash NVARCHAR(64)     NULL,
    hash          NVARCHAR(64)     NOT NULL,
    created_at    DATETIME2        NOT NULL
);
CREATE INDEX IX_audit_trail_actor ON dbo.audit_trail (actor);
CREATE INDEX IX_audit_trail_action ON dbo.audit_trail (action);
CREATE INDEX IX_audit_trail_created ON dbo.audit_trail (created_at);

CREATE TABLE dbo.audit_chain_state (
    id         INT          NOT NULL PRIMARY KEY,
    last_hash  NVARCHAR(64) NULL,
    last_index BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT CK_audit_chain_state_singleton CHECK (id = 0)
);
INSERT INTO dbo.audit_chain_state (id, last_hash, last_index) VALUES (0, NULL, 0);
