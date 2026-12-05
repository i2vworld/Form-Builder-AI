# Data Structures

## 1. Form Schema JSON (`schemaJson`)

Stored as an opaque JSON string in `Form_Templates.schema_json`. The backend never parses it.

### Top-Level Structure

```json
{
  "steps": [
    { "id": "step_xxxx", "title": "Step 1", "description": "", "fields": [...] }
  ]
}
```

Legacy fallback (no steps):
```json
{
  "fields": []
}
```

### Field Object (Common Properties)

| Field | Type | Default | Description |
|---|---|---|---|
| `id` | `string` | `"field_xxxx"` | Auto-generated UUID |
| `type` | `string` | — | See supported types below |
| `label` | `string` | `"New ... field"` | Display label |
| `required` | `boolean` | `false` | Whether field is mandatory |
| `placeholder` | `string` | `""` | Placeholder text |
| `validation` | `object` | `{}` | `{ pattern, patternMessage }` — regex validation |
| `condition` | `object` | `null` | Conditional visibility logic |
| `persistent` | `boolean` | `false` | Keep value across form sessions |
| `readOnly` | `boolean` | `false` | Field is display-only, not editable |
| `unique` | `boolean` | `false` | Value should be unique across submissions |

### Condition Object

| Field | Type | Description |
|---|---|---|
| `fieldId` | `string` | Controlling field ID; absent = always visible |
| `operator` | `string` | `equals` / `not_equals` / `contains` / `not_contains` / `starts_with` / `ends_with` / `greater_than` / `less_than` / `greater_than_or_equal` / `less_than_or_equal` / `is_empty` / `is_not_empty` |
| `value` | `string` | Value to compare; `"__today__"` magic value for dates |
| `message` | `string` | Custom error message when condition fails |

---

## 2. Field Types & Type-Specific Properties

### Text / Number / Email / Textarea
```json
{ "type": "text|number|email|textarea" }
```
Common properties only.

### Date
```json
{
  "type": "date",
  "dateValidation": {
    "enabled": true,
    "part": "year|month|day|age",
    "operator": "==|!=|>|<|>=|<=",
    "value": 18,
    "message": "Must be 18+"
  }
}
```

### Date Range
```json
{
  "type": "date_range",
  "dateRangeConfig": {
    "fromLabel": "From",
    "toLabel": "To"
  }
}
```

### Dropdown / Checkbox / Radio / Multi Select
```json
{
  "type": "dropdown|checkbox|radio|multi_select",
  "options": ["Option 1", "Option 2"]
}
```

### Cascading Dropdown
```json
{
  "type": "cascading_dropdown",
  "hierarchyData": "{...raw JSON...}",
  "hierarchyLevels": [
    { "dataKey": "states", "idKey": "id", "nameKey": "name", "childKey": "cities", "label": "State" }
  ]
}
```

### File
```json
{
  "type": "file",
  "fileConfig": {
    "maxSize": 5242880,
    "allowedTypes": ["image/*", "application/pdf"],
    "multiple": false
  }
}
```

### Range
```json
{
  "type": "range",
  "rangeConfig": {
    "min": 0,
    "max": 100,
    "step": 1,
    "defaultValue": 50
  }
}
```

### Group (Nested Fields)
```json
{
  "type": "group",
  "description": "Group description",
  "fields": [ /* child Field[] */ ]
}
```
Child values stored at top level of `formData`, **not nested**.

### Array Form (Repeating Rows)
```json
{
  "type": "array_form",
  "description": "Array description",
  "fields": [ /* template Field[] for each row */ ],
  "arrayFormConfig": {
    "addLabel": "Add Item",
    "removeLabel": "Remove"
  }
}
```

---

## 3. Submission Data (`submissionData`)

Stored as a JSON-stringified flat key-value map in `Form_Submissions.submission_data`.

### Structure
```json
{
  "field_id_1": "value",
  "field_id_2": "42",
  "field_id_3": "2024-01-15",
  "field_id_4": "Option A,Option B"
}
```

### Value Formats by Field Type

| Type | Stored Value | Example |
|---|---|---|
| `text` | Plain string | `"John Doe"` |
| `number` | Numeric string | `"42"` |
| `email` | Email string | `"a@b.com"` |
| `textarea` | Multiline string | `"Line 1\nLine 2"` |
| `date` | ISO date `YYYY-MM-DD` | `"2024-01-15"` |
| `date_range` | Object `{ from, to }` | `{"from":"2024-01-01","to":"2024-01-15"}` |
| `dropdown` | Single option string | `"Option A"` |
| `radio` | Single option string | `"Option A"` |
| `checkbox` | Comma-separated string | `"Option A,Option B"` |
| `multi_select` | Comma-separated string | `"Option A,Option C"` |
| `cascading_dropdown` | JSON string of `[{id, name}]` | `'[{"id":"1","name":"India"}]'` |
| `file` | Blob URL path | `"/uploads/uuid/file.pdf"` |
| `range` | Numeric string | `"75"` |
| `group` | Flat at top level (own field IDs) | `"child_value"` |
| `array_form` | JSON string of row objects | `'[{"child1":"a"}]'` |

**Rules:**
- Empty/unset fields → `""`
- `checkbox`/`multi_select` → comma-separated string (no spaces after comma in storage, but may appear with spaces in display)
- `cascading_dropdown` → JSON-array string `'[{id, name}]'`
- `array_form` → JSON-array string `'[{row fields}]'`
- `date_range` → plain JS object (not stringified)
- `group` children → stored at root level under their own `fieldId`

---

## 4. API DTOs

### FormTemplateRequest (POST/PUT `/api/forms`)
```json
{
  "name": "string (required)",
  "description": "string",
  "schemaJson": "string (required) — JSON string of form schema"
}
```

### FormTemplateResponse (GET `/api/forms`)
```json
{
  "id": "UUID",
  "name": "string",
  "description": "string",
  "schemaJson": "string",
  "createdAt": "ISO datetime",
  "updatedAt": "ISO datetime",
  "isActive": true
}
```

### FormSubmissionRequest (POST `/api/forms/{id}/submit`)
```json
{
  "submissionData": "string (required) — JSON-stringified form data",
  "submittedBy": "string (optional)"
}
```

### FormSubmissionResponse (GET)
```json
{
  "id": "UUID",
  "formTemplateId": "UUID",
  "submissionData": "string",
  "submittedAt": "ISO datetime",
  "submittedBy": "string",
  "attachments": [
    {
      "id": "UUID",
      "submissionId": "UUID",
      "fileName": "string",
      "blobUrl": "string",
      "fileSize": 12345,
      "mimeType": "image/png",
      "uploadedAt": "ISO datetime"
    }
  ]
}
```

### SasUrlResponse (POST `/api/files/upload`)
```json
{
  "sasUrl": "string (only for Azure storage)",
  "blobUrl": "string",
  "fileName": "string"
}
```

---

## 5. Data Flow Diagram

```
Create Form:
  Frontend ──→ FormTemplateRequest (name, description, schemaJson string)
              ↓
           Form_Templates.schema_json (opaque string, never parsed)

Submit Form:
  Frontend ──→ FormSubmissionRequest (submissionData string, submittedBy)
              ↓
           Form_Submissions.submission_data (opaque string, never parsed)

Upload File:
  Frontend ──→ MultipartFile
              ↓
           FileStorageService.uploadFile()
              ↓
           Azure Blob / Local Disk ←── blob_url stored in File_Attachments
```

---

## 6. Database Column-to-Entity Mapping

| SQL Column | Java Entity Field | Java Type |
|---|---|---|
| `Form_Templates.id` | `id` | `UUID` |
| `Form_Templates.name` | `name` | `String` |
| `Form_Templates.description` | `description` | `String` |
| `Form_Templates.schema_json` | `schemaJson` | `String` (NVARCHAR(MAX)) |
| `Form_Templates.created_at` | `createdAt` | `LocalDateTime` |
| `Form_Templates.updated_at` | `updatedAt` | `LocalDateTime` |
| `Form_Templates.is_active` | `isActive` | `boolean` |
| `Form_Submissions.id` | `id` | `UUID` |
| `Form_Submissions.form_template_id` | `formTemplateId` | `UUID` |
| `Form_Submissions.submission_data` | `submissionData` | `String` (NVARCHAR(MAX)) |
| `Form_Submissions.submitted_at` | `submittedAt` | `LocalDateTime` |
| `Form_Submissions.submitted_by` | `submittedBy` | `String` |
| `File_Attachments.id` | `id` | `UUID` |
| `File_Attachments.submission_id` | `submissionId` | `UUID` |
| `File_Attachments.file_name` | `fileName` | `String` |
| `File_Attachments.blob_url` | `blobUrl` | `String` |
| `File_Attachments.file_size` | `fileSize` | `Long` |
| `File_Attachments.mime_type` | `mimeType` | `String` |
| `File_Attachments.uploaded_at` | `uploadedAt` | `LocalDateTime` |




