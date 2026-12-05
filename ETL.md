# ETL — Extract, Transform, Load

## 1. Current Data Flow (Application-Level ETL)

```
[Browser]                    [Spring Boot Backend]                 [SQL Server / Azure Blob]
─────────                    ─────────────────────                 ──────────────────────────
```

### Extract
```
User fills form fields in React UI
         │
         ▼
formData = {
  "field_xxx": "John Doe",
  "field_yyy": "42",
  "field_zzz": "2024-01-15"
}
```

### Transform
```js
// Frontend: JSON.stringify() before API call
const body = {
  submissionData: JSON.stringify(formData),   // flatten to string
  submittedBy: "user@example.com"
};
```

### Load
```
POST /api/forms/{formId}/submit
         │
         ▼
FormSubmissionService.submit()
         │
         ▼
Form_Submissions table:
┌──────────────────────────────────────┐
│ submission_data = '{"field_x":"..."}'│  ← stored as opaque JSON string
│ form_template_id  = <UUID>          │
│ submitted_at      = 2024-01-15T...  │
│ submitted_by      = "user@..."      │
└──────────────────────────────────────┘
```

**Key point:** The backend treats `submissionData` as an opaque string — no parsing, no validation, no transformation. All structure lives in the frontend.

---

## 2. Exporting Submission Data to Structured Formats

Since `submissionData` is a JSON string, exporting requires:
1. Fetch submission rows from the API
2. Parse the JSON
3. Flatten nested fields into columns
4. Write to target format

### Example: Export to CSV via API

**Backend endpoint** — add to `FormSubmissionController.java`:

```java
@GetMapping("/{formId}/submit/export")
public ResponseEntity<byte[]> exportSubmissions(@PathVariable UUID formId) throws IOException {
    FormTemplate template = templateService.getById(formId);
    @SuppressWarnings("unchecked")
    Map<String, Object> schema = new ObjectMapper().readValue(template.getSchemaJson(), Map.class);
    List<String> columns = extractAllFieldIds(schema);

    List<FormSubmission> submissions = submissionRepository.findByFormTemplateIdOrderBySubmittedAtDesc(formId);

    StringBuilder csv = new StringBuilder();
    // Header row
    csv.append("submitted_at,submitted_by,");
    csv.append(String.join(",", columns));
    csv.append("\n");

    ObjectMapper mapper = new ObjectMapper();
    for (FormSubmission sub : submissions) {
        csv.append(sub.getSubmittedAt()).append(",");
        csv.append(Optional.ofNullable(sub.getSubmittedBy()).orElse("")).append(",");

        Map<String, Object> data = mapper.readValue(sub.getSubmissionData(), Map.class);
        for (String col : columns) {
            Object val = data.get(col);
            if (val != null) {
                String escaped = val.toString().replace("\"", "\"\"");
                csv.append("\"").append(escaped).append("\"");
            }
            csv.append(",");
        }
        csv.setLength(csv.length() - 1); // remove trailing comma
        csv.append("\n");
    }

    byte[] bytes = csv.toString().getBytes(StandardCharsets.UTF_8);
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_OCTET_STREAM);
    headers.setContentDisposition(ContentDisposition.attachment().filename(template.getName() + "_submissions.csv").build());
    return new ResponseEntity<>(bytes, headers, HttpStatus.OK);
}
```

**Column extraction helper:**

```java
private List<String> extractAllFieldIds(Map<String, Object> schema) {
    List<String> ids = new ArrayList<>();
    List<Map<String, Object>> steps = (List<Map<String, Object>>) schema.get("steps");
    if (steps == null) return ids;

    for (Map<String, Object> step : steps) {
        List<Map<String, Object>> fields = (List<Map<String, Object>>) step.get("fields");
        if (fields == null) continue;
        for (Map<String, Object> field : fields) {
            collectFieldIds(field, ids);
        }
    }
    return ids;
}

private void collectFieldIds(Map<String, Object> field, List<String> ids) {
    ids.add((String) field.get("id"));
    List<Map<String, Object>> children = (List<Map<String, Object>>) field.get("fields");
    if (children != null) {
        for (Map<String, Object> child : children) {
            collectFieldIds(child, ids);
        }
    }
}
```

### CSV Output Example

```csv
submitted_at,submitted_by,field_90546748,field_d1d40d1b,field_b9fb2fd1,...
2024-01-15T10:30:00,john@example.com,John Doe,1990-05-20,Male,...
2024-01-16T14:00:00,jane@example.com,Jane Smith,1985-08-10,Female,...
```

### For Excel (XLSX)

Use Apache POI:

```xml
<dependency>
    <groupId>org.apache.poi</groupId>
    <artifactId>poi-ooxml</artifactId>
    <version>5.2.5</version>
</dependency>
```

Or use a lighter approach — return CSV and let the client open in Excel.

---

## 3. ETL Pipeline Design for Analytics

For reporting or analytics, pipe the data into a dedicated store.

### Architecture

```
[SQL Server: Form_Submissions]
         │
         ▼ (Extract)
   ETL Scheduler (cron / batch)
         │
         ▼ (Transform)
   Parse JSON → flatten → type-cast → validate
         │
         ▼ (Load)
   [Analytics DB / Data Warehouse / Data Lake]
         │
         ▼
   [Power BI / Grafana / Reporting Tool]
```

### Option A: SQL-Based (T-SQL)

Use `OPENJSON` to parse `submission_data` directly in SQL Server:

```sql
-- Create a view that flattens submissions
CREATE VIEW vw_SubmissionFlat AS
SELECT
    s.id AS submission_id,
    s.form_template_id,
    s.submitted_at,
    s.submitted_by,
    j.*
FROM Form_Submissions s
CROSS APPLY OPENJSON(s.submission_data)
    WITH (
        field_90546748 NVARCHAR(255) '$.field_90546748',
        field_d1d40d1b NVARCHAR(255) '$.field_d1d40d1b',
        field_b9fb2fd1 NVARCHAR(255) '$.field_b9fb2fd1'
        -- add all field IDs as columns
    ) j;
```

**Pros:** No code needed, runs in-database.  
**Cons:** Schema is dynamic — every form template has different columns. Requires maintaining multiple views.

### Option B: Spring Boot Batch Job

Using Spring Batch with a scheduled task:

```
Step 1: Read     — JdbcPagingItemReader for Form_Submissions
Step 2: Process  — Parse JSON, flatten, apply transformations
Step 3: Write    — JdbcBatchItemWriter to analytics table
```

```java
@Component
public class SubmissionExportJob {

    private final JdbcTemplate jdbc;

    @Scheduled(cron = "0 0 2 * * ?") // daily at 2 AM
    public void run() {
        String sql = """
            INSERT INTO analytics.submissions_flat
                (submission_id, form_template_id, submitted_at, field_id, field_value)
            SELECT
                s.id,
                s.form_template_id,
                s.submitted_at,
                j.[key] AS field_id,
                j.[value] AS field_value
            FROM Form_Submissions s
            CROSS APPLY OPENJSON(s.submission_data) j
            WHERE s.submitted_at > COALESCE(
                (SELECT MAX(last_run) FROM analytics.etl_log), '1970-01-01'
            )
        """;
        jdbc.update(sql);
        jdbc.update("INSERT INTO analytics.etl_log (last_run) VALUES (GETDATE())");
    }
}
```

### Option C: Python ETL Script (Offline)

```python
import pyodbc, json, csv
from datetime import datetime

conn = pyodbc.connect('DRIVER={ODBC Driver 17 for SQL Server};SERVER=localhost;DATABASE=i2v_db;UID=Node_user;PWD=Node@12345')
cursor = conn.cursor()

cursor.execute("SELECT id, form_template_id, submission_data, submitted_at, submitted_by FROM Form_Submissions")

with open(f'export_{datetime.now():%Y%m%d}.csv', 'w', newline='', encoding='utf-8') as f:
    writer = None
    for row in cursor.fetchall():
        data = json.loads(row.submission_data)
        if writer is None:
            field_ids = list(data.keys())
            writer = csv.DictWriter(f, fieldnames=['submission_id', 'submitted_at', 'submitted_by'] + field_ids)
            writer.writeheader()
        flat = {**data, 'submission_id': row.id, 'submitted_at': row.submitted_at, 'submitted_by': row.submitted_by}
        writer.writerow(flat)
```

### Recommended Approach

| Approach | When to Use |
|---|---|
| **SQL OPENJSON views** | Simple ad-hoc queries, small scale |
| **Spring Batch job** | Already in Java ecosystem, needs scheduling |
| **Python script** | Heavy transformations, ML pipelines, data lake export |
| **Dedicated ETL tool (Airbyte, Fivetran)** | Enterprise, many sources, managed pipeline |

---

## Summary: Data Shape at Each Stage

```
Stage       Format               Example
─────       ──────               ───────
Extract     JS Object            { "field_xxx": "John", "field_yyy": "42" }
Transform   JSON string          '{"field_xxx":"John","field_yyy":"42"}'
Load        NVARCHAR(MAX)        Stored in submission_data column
Re-Extract  JSON string (DB)     Read from SQL Server
Re-Transform Parsed + flattened  Rows with typed columns (VARCHAR, INT, DATE)
Re-Load     Analytics table      Structured schema for querying
```
