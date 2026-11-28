package com.tracepad;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Starts the full Spring Boot application against a real Postgres container
 * and verifies that V1__init.sql created every expected table.
 */
@SpringBootTest
@Testcontainers
class MigrationTest {

    @Container
    static PostgreSQLContainer<?> postgres =
            new PostgreSQLContainer<>("postgres:16-alpine")
                    .withDatabaseName("tracepad_test")
                    .withUsername("tracepad")
                    .withPassword("tracepad");

    @DynamicPropertySource
    static void overrideDataSourceProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    JdbcTemplate jdbc;

    // Every server table from docs/Tracepad-Schema.md, except payments (v2).
    private static final List<String> EXPECTED_TABLES = List.of(
            "users",
            "devices",
            "refresh_tokens",
            "password_reset_tokens",
            "notes",
            "note_versions",
            "checklist_ticks",
            "drafts",
            "conflicts",
            "history_events",
            "labels",
            "note_labels",
            "reminders",
            "web_push_subscriptions",
            "change_log",
            "sync_state",
            "tombstones"
    );

    @Test
    void migrationCreatesAllTables() {
        for (String table : EXPECTED_TABLES) {
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.tables " +
                    "WHERE table_schema = 'public' AND table_name = ?",
                    Integer.class,
                    table
            );
            assertThat(count)
                    .as("Table '%s' should exist after V1 migration", table)
                    .isEqualTo(1);
        }
    }

    @Test
    void migrationCreatesKeyIndexes() {
        List<String> expectedIndexes = List.of(
                "users_email_uq",
                "devices_user_idx",
                "notes_board_idx",
                "notes_trash_idx",
                "note_versions_note_idx",
                "labels_name_uq",
                "change_log_pull_idx",
                "tombstones_age_idx",
                "reminders_due_idx"
        );
        for (String idx : expectedIndexes) {
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM pg_indexes " +
                    "WHERE schemaname = 'public' AND indexname = ?",
                    Integer.class,
                    idx
            );
            assertThat(count)
                    .as("Index '%s' should exist after V1 migration", idx)
                    .isEqualTo(1);
        }
    }
}
