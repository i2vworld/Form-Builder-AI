# Backend Architecture

## Tech Stack

- **Framework:** Spring Boot 3.2.5, Java 17
- **Database:** SQL Server + Spring Data JPA / Hibernate
- **File Storage:** Azure Blob Storage (or local filesystem fallback)
- **Security:** CSRF disabled, all `/api/**` public, stateless sessions
- **Build:** Maven

---

## Layered Architecture

```
Controller  ──►  Service  ──►  Repository  ──►  Entity / DB
     │                  │
     └── DTOs ◄─────────┘
```

### 1. Controller Layer — `controller/`

| Controller | Base Path | Responsibility |
|---|---|---|
| `FormTemplateController` | `/api/forms` | CRUD + activate/deactivate form templates |
| `FormSubmissionController` | `/api/forms/{formId}/submit` | Submit, list, update form submissions |
| `FileController` | `/api/files` | Upload (with/without submission link), delete files |

All controllers return `ResponseEntity<DTO>` and delegate to service layer.

### 2. Service Layer — `service/`

| Service | Responsibility |
|---|---|
| `FormTemplateService` | Create, read, update, delete templates; toggle/set active status; cascade-delete submissions + attachments |
| `FormSubmissionService` | Submit form data (with active-check), list/get/update submissions; attach files to submissions |
| `FileStorageService` *(interface)* | Upload, delete, load files |
| `LocalFileStorageService` | Stores files on local disk under `./uploads/{uuid}/{filename}` (active when `file.storage.type=local`) |
| `AzureBlobStorageService` | Stores files in Azure Blob container; generates SAS URLs with 1-year read permission (active when `file.storage.type=azure`) |

File storage is **pluggable** — switch via `file.storage.type` in `application.yml`.

### 3. Repository Layer — `repository/`

Spring Data JPA interfaces with custom query methods:

- `FormTemplateRepository` — `findByIsActiveTrueOrderByCreatedAtDesc()`, `findAllByOrderByCreatedAtDesc()`
- `FormSubmissionRepository` — `findByFormTemplateIdOrderBySubmittedAtDesc()`, `findByIdAndFormTemplateId()`, `deleteByFormTemplateId()`
- `FileAttachmentRepository` — `findBySubmissionId()`, `deleteBySubmissionId()`

### 4. Entity Layer — `entity/`

| Entity | Table | Key Fields |
|---|---|---|
| `FormTemplate` | `Form_Templates` | id (UUID), name, description, schemaJson (JSON string), createdAt, updatedAt, isActive |
| `FormSubmission` | `Form_Submissions` | id (UUID), formTemplateId (FK), submissionData (JSON string), submittedAt, submittedBy |
| `FileAttachment` | `File_Attachments` | id (UUID), submissionId (FK), fileName, blobUrl, fileSize, mimeType, uploadedAt |

All IDs use `UUID` with auto-generation.

### 5. DTO Layer — `dto/`

- `FormTemplateRequest` / `FormTemplateResponse`
- `FormSubmissionRequest` / `FormSubmissionResponse` (includes `List<FileAttachmentResponse>`)
- `FileAttachmentResponse`
- `SasUrlResponse` (sasUrl, blobUrl, fileName)

---

## Config — `config/`

| Class | Purpose |
|---|---|
| `CorsConfig` | CORS filter allowing configurable origins, all headers/methods. Applied to `/api/**`. |
| `SecurityConfig` | Disables CSRF, permits all `/api/**` requests, stateless sessions. No authentication. |
| `AzureBlobConfig` | Creates `BlobServiceClient` bean from connection string. Only loads when `file.storage.type=azure`. |
| `WebConfig` | Serves local uploads via `/uploads/**` resource handler. |

---

## Data Flow

```
Frontend                    Backend                         SQL Server / Azure Blob
────────                    ───────                         ──────────────────────
                          ┌──────────┐
Create Form  ──POST──►    │Controller│──► FormTemplateService ──► Form_Templates
                          └──────────┘
                          ┌──────────┐
Submit Form  ──POST──►    │Controller│──► FormSubmissionService ──► Form_Submissions
                          └──────────┘
                          ┌──────────┐
Upload File  ──POST──►    │Controller│──► AzureBlobStorageService ──► Azure Blob Container
                          │          │──► FormSubmissionService  ──► File_Attachments
                          └──────────┘
```

---

## API Summary

### Form Templates — `/api/forms`
| Method | Path | Description |
|---|---|---|
| POST | `/api/forms` | Create |
| GET | `/api/forms` | List all |
| GET | `/api/forms/{id}` | Get by ID |
| PUT | `/api/forms/{id}` | Update |
| DELETE | `/api/forms/{id}` | Delete (cascade) |
| PATCH | `/api/forms/{id}/toggle-active` | Toggle active |
| PUT | `/api/forms/{id}/active?active=` | Set active |

### Form Submissions — `/api/forms/{formId}/submit`
| Method | Path | Description |
|---|---|---|
| POST | `/api/forms/{formId}/submit` | Submit |
| GET | `/api/forms/{formId}/submit` | List by form |
| GET | `/api/forms/{formId}/submit/{submissionId}` | Get by ID |

### Files — `/api/files`
| Method | Path | Description |
|---|---|---|
| POST | `/api/files/upload` | Upload (unassociated) |
| POST | `/api/files/upload/{submissionId}` | Upload + attach |
| DELETE | `/api/files?blobUrl=` | Delete file |

---

---

## Database Schema — SQL Server

### Table: `Form_Templates`

Stores dynamic form definitions.

| Column | Type | Constraints | Notes |
|---|---|---|---|
| id | `UNIQUEIDENTIFIER` | PK, NOT NULL, DEFAULT NEWID() | UUID auto-generated |
| name | `NVARCHAR(255)` | NOT NULL | Form display name |
| description | `NVARCHAR(MAX)` | NULL | Optional description |
| schema_json | `NVARCHAR(MAX)` | NULL | JSON — field definitions |
| created_at | `DATETIME2` | NOT NULL, DEFAULT GETDATE() | Auto-set on persist |
| updated_at | `DATETIME2` | NULL | Auto-updated |
| is_active | `BIT` | NOT NULL, DEFAULT 1 | Soft-delete flag |

### Table: `Form_Submissions`

Stores submitted form data linked to a template.

| Column | Type | Constraints | Notes |
|---|---|---|---|
| id | `UNIQUEIDENTIFIER` | PK, NOT NULL, DEFAULT NEWID() | UUID auto-generated |
| form_template_id | `UNIQUEIDENTIFIER` | NOT NULL, FK → Form_Templates(id) | Parent template |
| submission_data | `NVARCHAR(MAX)` | NULL | JSON — submitted values |
| submitted_at | `DATETIME2` | NOT NULL, DEFAULT GETDATE() | Auto-set on persist |
| submitted_by | `NVARCHAR(255)` | NULL | Optional submitter identifier |

### Table: `File_Attachments`

Stores metadata for files uploaded with a submission.

| Column | Type | Constraints | Notes |
|---|---|---|---|
| id | `UNIQUEIDENTIFIER` | PK, NOT NULL, DEFAULT NEWID() | UUID auto-generated |
| submission_id | `UNIQUEIDENTIFIER` | NOT NULL, FK → Form_Submissions(id) | Parent submission |
| file_name | `NVARCHAR(255)` | NOT NULL | Original filename |
| blob_url | `NVARCHAR(MAX)` | NOT NULL | Azure Blob URL or local path |
| file_size | `BIGINT` | NULL | Size in bytes |
| mime_type | `NVARCHAR(255)` | NULL | e.g. `image/png` |
| uploaded_at | `DATETIME2` | NOT NULL, DEFAULT GETDATE() | Auto-set on persist |

### DDL

```sql
CREATE TABLE Form_Templates (
    id              UNIQUEIDENTIFIER PRIMARY KEY DEFAULT NEWID(),
    name            NVARCHAR(255) NOT NULL,
    description     NVARCHAR(MAX),
    schema_json     NVARCHAR(MAX),
    created_at      DATETIME2 NOT NULL DEFAULT GETDATE(),
    updated_at      DATETIME2,
    is_active       BIT NOT NULL DEFAULT 1
);

CREATE TABLE Form_Submissions (
    id                UNIQUEIDENTIFIER PRIMARY KEY DEFAULT NEWID(),
    form_template_id  UNIQUEIDENTIFIER NOT NULL,
    submission_data   NVARCHAR(MAX),
    submitted_at      DATETIME2 NOT NULL DEFAULT GETDATE(),
    submitted_by      NVARCHAR(255),
    CONSTRAINT FK_Submission_Template
        FOREIGN KEY (form_template_id) REFERENCES Form_Templates(id)
        ON DELETE CASCADE
);

CREATE TABLE File_Attachments (
    id              UNIQUEIDENTIFIER PRIMARY KEY DEFAULT NEWID(),
    submission_id   UNIQUEIDENTIFIER NOT NULL,
    file_name       NVARCHAR(255) NOT NULL,
    blob_url        NVARCHAR(MAX) NOT NULL,
    file_size       BIGINT,
    mime_type       NVARCHAR(255),
    uploaded_at     DATETIME2 NOT NULL DEFAULT GETDATE(),
    CONSTRAINT FK_Attachment_Submission
        FOREIGN KEY (submission_id) REFERENCES Form_Submissions(id)
        ON DELETE CASCADE
);

-- Indexes for faster lookups
CREATE INDEX IX_Submissions_TemplateId
    ON Form_Submissions(form_template_id);
CREATE INDEX IX_Attachments_SubmissionId
    ON File_Attachments(submission_id);
```

### Entity-Relationship Diagram (Text)

```
Form_Templates
├── id ──────────────────┐
│                        │
└── form_template_id ◄───┘ (1:N)
         │
    Form_Submissions
    ├── id ──────────────┐
    │                    │
    └── submission_id ◄──┘ (1:N)
             │
        File_Attachments
```

- One `Form_Template` → many `Form_Submissions`
- One `Form_Submission` → many `File_Attachments`
- Both relationships use `ON DELETE CASCADE`

---

## Design Notes

- **Dynamic forms:** `schemaJson` and `submissionData` are treated as opaque JSON strings — the backend performs no validation or parsing of the schema structure.
- **Cascade delete:** Deleting a form template manually cascades to submissions then file attachments (no JPA cascade annotation — done manually in service).
- **No authentication:** All API endpoints are public. Add Spring Security filters to restrict access if needed.
- **Hibernate `ddl-auto: update`:** Tables are auto-created on startup. For production, switch to `validate` and manage schema via migrations.
