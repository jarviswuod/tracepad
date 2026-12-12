package com.tracepad;

import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.jdbc.SqlConfig;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * The base for every test that needs the app and a real Postgres.
 *
 * One container serves the whole test run, so Spring can reuse one app context across classes
 * instead of starting Postgres, Flyway and the app once per class. Testcontainers removes the
 * container when the JVM exits. Each class still starts with empty tables, as it did with its own
 * container: reset-db.sql truncates every table except Flyway's history before the class runs.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Sql(scripts = "classpath:reset-db.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS,
        config = @SqlConfig(separator = ScriptUtils.EOF_STATEMENT_SEPARATOR))
public abstract class PostgresTest {
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("tracepad_test").withUsername("tracepad").withPassword("tracepad");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void postgresProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }
}
