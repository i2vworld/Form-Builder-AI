package com.generalform;

import com.generalform.audit.AuditEntry;
import com.generalform.audit.AuditTrailService;
import com.generalform.entity.FormTemplate;
import com.generalform.repository.FormTemplateRepository;
import com.generalform.security.AppUser;
import com.generalform.security.Role;
import com.generalform.security.UserRepository;
import org.dbunit.database.DatabaseConnection;
import org.dbunit.database.IDatabaseConnection;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.testcontainers.containers.MSSQLServerContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration test against a real SQL Server (Testcontainers mssql:2022):
 * verifies Flyway migrations apply cleanly, JPA persists correctly, the audit
 * hash chain is intact end-to-end, and DBUnit can read the schema.
 *
 * Requires a Docker engine (CI / developer machine). Skipped automatically
 * when Docker is unavailable by JUnit/Testcontainers failure handling; run
 * explicitly with: mvn verify -Dit.test=SqlServerIntegrationTest
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class SqlServerIntegrationTest {

    @Container
    @ServiceConnection
    static final MSSQLServerContainer<?> SQL_SERVER = new MSSQLServerContainer<>("mcr.microsoft.com/mssql/server:2022-latest")
            .acceptLicense();

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private FormTemplateRepository formTemplateRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private AuditTrailService auditTrailService;

    @Test
    @DisplayName("Flyway applied all migrations on a fresh SQL Server")
    void flywayMigrationsApplied() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = 1", Integer.class);
        assertThat(count).isGreaterThanOrEqualTo(3);
        Integer tables = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM sys.tables
                WHERE name IN ('Form_Templates', 'Form_Submissions', 'Form_Export_Configs', 'File_Attachments',
                               'audit_trail', 'audit_chain_state', 'general_form_user')
                """, Integer.class);
        assertThat(tables).isEqualTo(7);
    }

    @Test
    @DisplayName("JPA persists and reads a form template on SQL Server")
    void jpaRoundtrip() {
        FormTemplate template = FormTemplate.builder()
                .name("Integration Test Form")
                .description("created by SqlServerIntegrationTest")
                .schemaJson("{\"steps\": []}")
                .build();
        FormTemplate saved = formTemplateRepository.save(template);
        assertThat(saved.getId()).isNotNull();
        assertThat(formTemplateRepository.findById(saved.getId()))
                .isPresent()
                .get()
                .extracting(FormTemplate::getName)
                .isEqualTo("Integration Test Form");
    }

    @Test
    @DisplayName("users persist with BCrypt password hashes and role authorities")
    void userRoundtrip() {
        AppUser user = AppUser.builder()
                .username("it-auditor")
                .email("it-auditor@i2vworld.com")
                .passwordHash(passwordEncoder.encode("s3cr3t-P@ss!"))
                .fullName("IT Auditor")
                .role(Role.AUDITOR)
                .enabled(true)
                .build();
        userRepository.save(user);
        assertThat(userRepository.findByUsername("it-auditor")).isPresent();
        assertThat(passwordEncoder.matches("s3cr3t-P@ss!",
                userRepository.findByUsername("it-auditor").orElseThrow().getPasswordHash())).isTrue();
        assertThat(userRepository.findByUsername("it-auditor").orElseThrow().getAuthorities())
                .anyMatch(a -> a.getAuthority().equals("ROLE_AUDITOR"));
    }

    @Test
    @DisplayName("audit trail persists with a verifiable SHA-256 chain on SQL Server")
    void auditChainPersistsAndVerifies() {
        auditTrailService.record("it-auditor", "IT_TEST", "FormTemplate", "chain-test",
                Map.of("stage", "one"), "127.0.0.1");
        auditTrailService.record("it-auditor", "IT_TEST", "FormTemplate", "chain-test",
                Map.of("stage", "two"), "127.0.0.1");

        Map<String, Object> result = auditTrailService.verifyChain();
        assertThat(result.get("valid")).isEqualTo(true);
        assertThat((int) result.get("verifiedEntries")).isGreaterThanOrEqualTo(2);

        Integer rows = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_trail", Integer.class);
        assertThat(rows).isGreaterThanOrEqualTo(2);
    }

    @Test
    @DisplayName("DBUnit can connect and read the schema on SQL Server")
    void dbunitReadsSchema() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                SQL_SERVER.getJdbcUrl(), SQL_SERVER.getUsername(), SQL_SERVER.getPassword())) {
            IDatabaseConnection dbUnit = new DatabaseConnection(connection);
            assertThat(dbUnit.createDataSet(new String[]{"flyway_schema_history"}).getTable("flyway_schema_history").getRowCount())
                    .isGreaterThanOrEqualTo(3);
            assertThat(dbUnit.createDataSet(new String[]{"audit_chain_state"}).getTable("audit_chain_state").getRowCount())
                    .isEqualTo(1);
            assertThat(dbUnit.createDataSet(new String[]{"Form_Templates"}).getTable("Form_Templates").getRowCount())
                    .isGreaterThanOrEqualTo(0);
        }
    }
}
