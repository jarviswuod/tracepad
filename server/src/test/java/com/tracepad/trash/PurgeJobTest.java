package com.tracepad.trash;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The daily purge job, with a clock the test moves: 30-day trash, 60-day
 * tombstones, the purge row devices pull, and delete forever on the same path.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class PurgeJobTest {
    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("tracepad_test").withUsername("tracepad").withPassword("tracepad");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    /** A clock the test sets by hand. */
    static final class TestClock extends Clock {
        private volatile Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);

        void set(Instant instant) {
            now = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @TestConfiguration
    static class ClockConfig {
        @Bean
        @Primary
        TestClock testClock() {
            return new TestClock();
        }
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    TestClock clock;
    @Autowired
    PurgeJob job;

    private final ObjectMapper json = new ObjectMapper();
    /**
     * The moment every test starts at. Tokens are checked against the real clock,
     * so it starts there.
     */
    private Instant start;

    @BeforeEach
    void startNow() {
        start = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        clock.set(start);
    }

    private record Account(UUID userId, UUID deviceId, String token) {
    }

    private Account account() throws Exception {
        UUID device = UUID.randomUUID();
        MvcResult r = mvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content(
                """
                        {"email":"purge-%s@example.com","password":"correct horse","device_id":"%s","device_name":"Laptop","platform":"web"}
                        """
                        .formatted(UUID.randomUUID(), device)))
                .andReturn();
        JsonNode body = json.readTree(r.getResponse().getContentAsString());
        return new Account(UUID.fromString(body.at("/user/id").asText()), device, body.get("access_token").asText());
    }

    private Account secondDevice(Account a) throws Exception {
        UUID device = UUID.randomUUID();
        String email = jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, a.userId());
        MvcResult r = mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
                {"email":"%s","password":"correct horse","device_id":"%s","device_name":"Phone","platform":"android"}
                """.formatted(email, device))).andReturn();
        return new Account(a.userId(), device,
                json.readTree(r.getResponse().getContentAsString()).get("access_token").asText());
    }

    private JsonNode push(Account a, String rows) throws Exception {
        MvcResult r = mvc.perform(post("/sync/push").contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + a.token())
                .content("{\"device_id\":\"%s\",\"rows\":[%s]}".formatted(a.deviceId(), rows))).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        JsonNode body = json.readTree(r.getResponse().getContentAsString());
        assertThat(body.get("rejected")).as("nothing rejected").isEmpty();
        return body;
    }

    private static String row(String type, UUID entityId, String op, String payload) {
        return """
                {"id":"%s","entity_type":"%s","entity_id":"%s","op":"%s","payload":%s,"client_at":"2025-03-01T08:00:00Z"}
                """
                .formatted(UUID.randomUUID(), type, entityId, op, payload);
    }

    private static String noteRow(UUID note, UUID version, Instant trashedAt) {
        return row("note", note, "update", """
                {"id":"%s","current_version_id":"%s","is_pinned":true,"is_archived":false,"color":null,
                 "trashed_at":%s,"created_at":"2025-01-01T08:00:00Z","updated_at":"2025-03-01T08:00:00Z"}
                """.formatted(note, version, trashedAt == null ? "null" : "\"" + trashedAt + "\""));
    }

    private static String versionRow(UUID version, UUID note, UUID device) {
        return row("version", version, "create", """
                {"id":"%s","note_id":"%s","parent_version_id":null,"device_id":"%s","kind":"text",
                 "title":"T","body":"words","checklist_items":null,"created_at":"2025-01-01T08:00:00Z"}
                """.formatted(version, note, device));
    }

    /**
     * Pushes a note with one version, a reminder and a history entry, trashed at
     * {@code trashedAt}.
     */
    private UUID note(Account a, Instant trashedAt) throws Exception {
        UUID note = UUID.randomUUID();
        UUID version = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        push(a, String.join(",", versionRow(version, note, a.deviceId()), noteRow(note, version, trashedAt),
                row("reminder", note, "create", """
                        {"note_id":"%s","fire_at":"2030-01-01T08:00:00Z","repeat_interval":null,"last_fired_at":null,
                         "dismissed_at":null,"updated_at":"2025-03-01T08:00:00Z"}
                        """.formatted(note)),
                row("history", event, "create", """
                        {"id":"%s","note_id":"%s","device_id":"%s","type":"trashed","payload":{},
                         "occurred_at":"2025-03-01T08:00:00Z"}
                        """.formatted(event, note, a.deviceId()))));
        return note;
    }

    private Instant daysAgo(int days) {
        return start.minus(Duration.ofDays(days));
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private boolean exists(UUID note) {
        return count("SELECT count(*) FROM notes WHERE id = ?", note) == 1;
    }

    private boolean hasTombstone(UUID note) {
        return count("SELECT count(*) FROM tombstones WHERE entity_id = ?", note) == 1;
    }

    @Test
    void aNoteTrashed29DaysAgoIsKeptAnd31DaysAgoIsPurgedWithATombstone() throws Exception {
        Account a = account();
        UUID recent = note(a, daysAgo(29));
        UUID old = note(a, daysAgo(31));
        UUID neverTrashed = note(a, null);

        job.purgeExpiredTrash();

        assertThat(exists(recent)).isTrue();
        assertThat(hasTombstone(recent)).isFalse();
        assertThat(exists(neverTrashed)).isTrue();

        assertThat(exists(old)).isFalse();
        // The cascade took everything on the note.
        assertThat(count("SELECT count(*) FROM note_versions WHERE note_id = ?", old)).isZero();
        assertThat(count("SELECT count(*) FROM reminders WHERE note_id = ?", old)).isZero();
        assertThat(count("SELECT count(*) FROM history_events WHERE note_id = ?", old)).isZero();
        // One purge row in the log, and the tombstone points at it.
        assertThat(count("SELECT count(*) FROM change_log WHERE entity_id = ? AND op = 'purge'", old)).isEqualTo(1);
        long seq = jdbc.queryForObject(
                "SELECT seq FROM change_log WHERE entity_id = ? AND op = 'purge'", Long.class, old);
        assertThat(jdbc.queryForObject("SELECT seq FROM tombstones WHERE entity_id = ?", Long.class, old))
                .isEqualTo(seq);
        assertThat(jdbc.queryForObject("SELECT user_id FROM tombstones WHERE entity_id = ?", UUID.class, old))
                .isEqualTo(a.userId());
        assertThat(jdbc.queryForObject("SELECT deleted_at FROM tombstones WHERE entity_id = ?",
                OffsetDateTime.class, old).toInstant()).isEqualTo(start);
        assertThat(jdbc.queryForObject("SELECT payload::text FROM change_log WHERE seq = ?", String.class, seq))
                .isEqualTo("{}");
        assertThat(jdbc.queryForObject("SELECT received_at FROM change_log WHERE seq = ?", OffsetDateTime.class,
                seq).toInstant()).isEqualTo(start);
    }

    @Test
    void theNextDayTheNote29DaysOldIsStillKeptAndTwoDaysLaterItIsGone() throws Exception {
        Account a = account();
        UUID note = note(a, daysAgo(29));
        clock.set(start.plus(Duration.ofDays(1)));
        job.purgeExpiredTrash();
        // Exactly 30 days is not "more than 30 days".
        assertThat(exists(note)).isTrue();
        clock.set(start.plus(Duration.ofDays(2)));
        job.purgeExpiredTrash();
        assertThat(exists(note)).isFalse();
        assertThat(hasTombstone(note)).isTrue();
    }

    @Test
    void runningTheJobAgainChangesNothing() throws Exception {
        Account a = account();
        UUID note = note(a, daysAgo(31));
        job.purgeExpiredTrash();
        job.purgeExpiredTrash();
        assertThat(count("SELECT count(*) FROM change_log WHERE entity_id = ? AND op = 'purge'", note)).isEqualTo(1);
        assertThat(hasTombstone(note)).isTrue();
    }

    @Test
    void thePurgeRowIsRecordedUnderTheDeviceThatLastChangedTheNote() throws Exception {
        Account laptop = account();
        Account phone = secondDevice(laptop);
        UUID note = note(laptop, null);
        UUID version = jdbc.queryForObject("SELECT current_version_id FROM notes WHERE id = ?", UUID.class, note);
        // The phone trashes it.
        push(phone, noteRow(note, version, daysAgo(31)));

        job.purgeExpiredTrash();

        assertThat(jdbc.queryForObject("SELECT device_id FROM change_log WHERE entity_id = ? AND op = 'purge'",
                UUID.class, note)).isEqualTo(phone.deviceId());
    }

    @Test
    void aPullReturnsThePurgeRowForTheTombstone() throws Exception {
        Account laptop = account();
        UUID note = note(laptop, daysAgo(31));
        job.purgeExpiredTrash();
        long seq = jdbc.queryForObject("SELECT seq FROM tombstones WHERE entity_id = ?", Long.class, note);

        Account phone = secondDevice(laptop);
        MvcResult r = mvc.perform(get("/sync/pull?device_id=" + phone.deviceId() + "&since=0")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + phone.token())).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        JsonNode changes = json.readTree(r.getResponse().getContentAsString()).get("changes");
        JsonNode last = changes.get(changes.size() - 1);
        assertThat(last.get("seq").asLong()).isEqualTo(seq);
        assertThat(last.get("entity_type").asText()).isEqualTo("note");
        assertThat(last.get("entity_id").asText()).isEqualTo(note.toString());
        assertThat(last.get("op").asText()).isEqualTo("purge");
        assertThat(last.get("device_id").asText()).isEqualTo(laptop.deviceId().toString());
        assertThat(last.get("device_name").asText()).isEqualTo("Laptop");
        assertThat(last.get("payload").isEmpty()).isTrue();
    }

    @Test
    void aTombstoneIsKept59DaysAndGoneAfter60() throws Exception {
        Account a = account();
        UUID note = note(a, daysAgo(31));
        job.purgeExpiredTrash();
        assertThat(hasTombstone(note)).isTrue();

        clock.set(start.plus(Duration.ofDays(59)));
        job.removeOldTombstones();
        assertThat(hasTombstone(note)).isTrue();

        clock.set(start.plus(Duration.ofDays(61)));
        job.removeOldTombstones();
        assertThat(hasTombstone(note)).isFalse();
        // The log keeps its purge row.
        assertThat(count("SELECT count(*) FROM change_log WHERE entity_id = ? AND op = 'purge'", note)).isEqualTo(1);
    }

    @Test
    void deleteForeverFromADeviceGoesThroughTheSamePurgePath() throws Exception {
        Account a = account();
        UUID note = note(a, daysAgo(1));
        JsonNode res = push(a, row("note", note, "purge", "{}"));
        long seq = res.at("/accepted/0/seq").asLong();

        assertThat(exists(note)).isFalse();
        assertThat(count("SELECT count(*) FROM note_versions WHERE note_id = ?", note)).isZero();
        assertThat(jdbc.queryForObject("SELECT seq FROM tombstones WHERE entity_id = ?", Long.class, note))
                .isEqualTo(seq);
        assertThat(jdbc.queryForObject("SELECT deleted_at FROM tombstones WHERE entity_id = ?",
                OffsetDateTime.class, note).toInstant()).isEqualTo(start);

        // The job finds nothing left to purge, and clears the tombstone after 60 days.
        job.purgeExpiredTrash();
        assertThat(count("SELECT count(*) FROM change_log WHERE entity_id = ? AND op = 'purge'", note)).isEqualTo(1);
        clock.set(start.plus(Duration.ofDays(61)));
        job.run();
        assertThat(hasTombstone(note)).isFalse();
    }

    @Test
    void theJobRunsOnceADayInUtc() throws Exception {
        Method run = PurgeJob.class.getMethod("run");
        Scheduled scheduled = run.getAnnotation(Scheduled.class);
        assertThat(scheduled).isNotNull();
        assertThat(scheduled.zone()).isEqualTo("UTC");
        assertThat(scheduled.cron()).isEqualTo("${tracepad.purge.cron:0 0 3 * * *}");

        CronExpression daily = CronExpression.parse("0 0 3 * * *");
        LocalDateTime first = daily.next(LocalDateTime.of(2025, 3, 1, 12, 0));
        assertThat(first).isEqualTo(LocalDateTime.of(2025, 3, 2, 3, 0));
        assertThat(daily.next(first)).isEqualTo(first.plusDays(1));
    }
}
