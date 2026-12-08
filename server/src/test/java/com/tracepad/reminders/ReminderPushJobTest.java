package com.tracepad.reminders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.lang.reflect.Method;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
 * The backup reminder push: the due query, push_sent_at set once, trashed and
 * dismissed reminders skipped, a moved time pushed again, and the endpoints a
 * browser subscribes with. The push services are replaced by a recorder.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class ReminderPushJobTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("tracepad_test").withUsername("tracepad").withPassword("tracepad");

    static final String PUBLIC_KEY;
    static final String PRIVATE_KEY;

    static {
        KeyPair pair = VapidKeys.newPair();
        PUBLIC_KEY = VapidKeys.publicKey(pair);
        PRIVATE_KEY = VapidKeys.privateKey(pair);
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("tracepad.push.vapid-public-key", () -> PUBLIC_KEY);
        registry.add("tracepad.push.vapid-private-key", () -> PRIVATE_KEY);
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

    record Sent(String endpoint, JsonNode payload) {
    }

    /**
     * Stands in for the push services. Records each send and answers with a set
     * status.
     */
    static final class RecordingSender implements PushSender {
        final List<Sent> sent = Collections.synchronizedList(new ArrayList<>());
        final Map<String, Integer> status = new HashMap<>();
        final Map<String, Exception> failure = new HashMap<>();
        private final ObjectMapper json = new ObjectMapper();

        @Override
        public boolean enabled() {
            return true;
        }

        @Override
        public int send(WebPushSubscription subscription, byte[] payload) throws Exception {
            sent.add(new Sent(subscription.getEndpoint(), json.readTree(payload)));
            Exception fail = failure.get(subscription.getEndpoint());
            if (fail != null) {
                throw fail;
            }
            return status.getOrDefault(subscription.getEndpoint(), 201);
        }

        List<Sent> to(String endpoint) {
            synchronized (sent) {
                return sent.stream().filter(s -> s.endpoint().equals(endpoint)).toList();
            }
        }

        List<Sent> about(UUID note) {
            synchronized (sent) {
                return sent.stream().filter(s -> s.payload().get("note_id").asText().equals(note.toString()))
                        .toList();
            }
        }
    }

    @TestConfiguration
    static class Fakes {
        @Bean
        @Primary
        TestClock testClock() {
            return new TestClock();
        }

        @Bean
        @Primary
        RecordingSender recordingSender() {
            return new RecordingSender();
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock clock;

    @Autowired
    RecordingSender sender;

    @Autowired
    ReminderPushJob job;

    @Autowired
    ReminderRepository reminders;

    private final ObjectMapper json = new ObjectMapper();

    /** Tokens are checked against the real clock, so every test starts there. */
    private Instant start;

    @BeforeEach
    void startNow() {
        start = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        clock.set(start);
        sender.sent.clear();
        sender.status.clear();
        sender.failure.clear();
    }

    private record Account(UUID userId, UUID deviceId, String token) {
    }

    private Account account() throws Exception {
        UUID device = UUID.randomUUID();
        MvcResult r = mvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content(
                """
                        {"email":"push-%s@example.com","password":"correct horse","device_id":"%s","device_name":"Laptop","platform":"web"}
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
                {"email":"%s","password":"correct horse","device_id":"%s","device_name":"Desktop","platform":"web"}
                """.formatted(email, device))).andReturn();
        return new Account(a.userId(), device,
                json.readTree(r.getResponse().getContentAsString()).get("access_token").asText());
    }

    private void push(Account a, String rows) throws Exception {
        MvcResult r = mvc.perform(post("/sync/push").contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + a.token())
                .content("{\"device_id\":\"%s\",\"rows\":[%s]}".formatted(a.deviceId(), rows))).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(json.readTree(r.getResponse().getContentAsString()).get("rejected")).as("nothing rejected")
                .isEmpty();
    }

    private static String row(String type, UUID entityId, String op, String payload) {
        return """
                {"id":"%s","entity_type":"%s","entity_id":"%s","op":"%s","payload":%s,"client_at":"2025-03-01T08:00:00Z"}
                """
                .formatted(UUID.randomUUID(), type, entityId, op, payload);
    }

    private static String noteRow(UUID note, UUID version, Instant trashedAt, Instant updatedAt) {
        return row("note", note, "update", """
                {"id":"%s","current_version_id":"%s","is_pinned":false,"is_archived":false,"color":null,
                 "trashed_at":%s,"created_at":"2025-01-01T08:00:00Z","updated_at":"%s"}
                """.formatted(note, version, trashedAt == null ? "null" : "\"" + trashedAt + "\"", updatedAt));
    }

    private static String reminderRow(UUID note, Instant fireAt, Instant lastFiredAt, Instant dismissedAt,
            Instant updatedAt) {
        return row("reminder", note, "update", """
                {"note_id":"%s","fire_at":"%s","repeat_interval":null,"last_fired_at":%s,
                 "dismissed_at":%s,"updated_at":"%s"}
                """.formatted(note, fireAt, quoted(lastFiredAt), quoted(dismissedAt), updatedAt));
    }

    private static String quoted(Instant at) {
        return at == null ? "null" : "\"" + at + "\"";
    }

    private record Pushed(UUID note, UUID version) {
    }

    /** Pushes a note titled {@code title} with a reminder at {@code fireAt}. */
    private Pushed noteWithReminder(Account a, String title, Instant fireAt) throws Exception {
        UUID note = UUID.randomUUID();
        UUID version = UUID.randomUUID();
        push(a, String.join(",", row("version", version, "create", """
                {"id":"%s","note_id":"%s","parent_version_id":null,"device_id":"%s","kind":"text",
                 "title":"%s","body":"words","checklist_items":null,"created_at":"2025-01-01T08:00:00Z"}
                """.formatted(version, note, a.deviceId(), title)),
                noteRow(note, version, null, Instant.parse("2025-03-01T08:00:00Z")),
                reminderRow(note, fireAt, null, null, Instant.parse("2025-03-01T08:00:00Z"))));
        return new Pushed(note, version);
    }

    private String subscribe(Account a) throws Exception {
        String endpoint = "https://push.example.test/send/" + UUID.randomUUID();
        MvcResult r = postSubscription(a, a.deviceId(), endpoint,
                "BNcRdreALRFXTkOOUHK1EtK2wtaz5Ry4YfYCA_0QTpQtUbVlUls0VJXg7A8u-Ts1XbjhazAkj7I99e8QcYP7DkM",
                "tBHItJI5svbpez7KI4CCXg");
        assertThat(r.getResponse().getStatus()).isEqualTo(204);
        return endpoint;
    }

    private MvcResult postSubscription(Account a, UUID device, String endpoint, String p256dh, String auth)
            throws Exception {
        return mvc.perform(post("/push/subscriptions").contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + a.token())
                .content("""
                        {"device_id":"%s","endpoint":"%s","keys":{"p256dh":"%s","auth":"%s"}}
                        """.formatted(device, endpoint, p256dh, auth)))
                .andReturn();
    }

    private OffsetDateTime pushSentAt(UUID note) {
        return jdbc.queryForObject("SELECT push_sent_at FROM reminders WHERE note_id = ?", OffsetDateTime.class,
                note);
    }

    private void moveClock(Duration by) {
        clock.set(start.plus(by));
    }

    // ---- the due query ----

    @Test
    void theDueQueryFindsOnlyRemindersThatAreDueNotDismissedNotPushedAndNotTrashed() throws Exception {
        Account a = account();
        Instant soon = start.plus(Duration.ofMinutes(1));
        UUID due = noteWithReminder(a, "Due", soon).note();
        UUID later = noteWithReminder(a, "Later", start.plus(Duration.ofHours(1))).note();
        UUID dismissed = noteWithReminder(a, "Dismissed", soon).note();
        push(a, reminderRow(dismissed, soon, null, start, Instant.parse("2025-03-02T08:00:00Z")));
        Pushed trashed = noteWithReminder(a, "Trashed", soon);
        push(a, noteRow(trashed.note(), trashed.version(), start, Instant.parse("2025-03-02T08:00:00Z")));
        UUID alreadySent = noteWithReminder(a, "Sent", soon).note();
        jdbc.update("UPDATE reminders SET push_sent_at = ? WHERE note_id = ?", OffsetDateTime.now(clock),
                alreadySent);
        UUID exactlyNow = noteWithReminder(a, "Now", start.plus(Duration.ofMinutes(2))).note();

        moveClock(Duration.ofMinutes(2));
        List<UUID> found = reminders.findDueForPush(OffsetDateTime.now(clock));

        assertThat(found).contains(due, exactlyNow).doesNotContain(later, dismissed, trashed.note(), alreadySent);
    }

    @Test
    void aDeletedAccountGetsNoPush() throws Exception {
        Account a = account();
        UUID note = noteWithReminder(a, "Gone", start.plus(Duration.ofMinutes(1))).note();
        jdbc.update("UPDATE users SET deleted_at = now() WHERE id = ?", a.userId());
        moveClock(Duration.ofMinutes(2));
        assertThat(reminders.findDueForPush(OffsetDateTime.now(clock))).doesNotContain(note);
    }

    // ---- the job ----

    @Test
    void aDueReminderIsPushedToEveryBrowserOfTheOwnerOnceAndPushSentAtIsSet() throws Exception {
        Account laptop = account();
        Account desktop = secondDevice(laptop);
        Account stranger = account();
        String laptopEndpoint = subscribe(laptop);
        String desktopEndpoint = subscribe(desktop);
        String strangerEndpoint = subscribe(stranger);
        Instant fireAt = start.plus(Duration.ofMinutes(1));
        UUID note = noteWithReminder(laptop, "Call mum", fireAt).note();

        // Not due yet.
        job.pushDue();
        assertThat(sender.about(note)).isEmpty();
        assertThat(pushSentAt(note)).isNull();

        moveClock(Duration.ofMinutes(2));
        job.pushDue();

        assertThat(sender.about(note)).extracting(Sent::endpoint)
                .containsExactlyInAnyOrder(laptopEndpoint, desktopEndpoint);
        assertThat(sender.to(strangerEndpoint)).isEmpty();
        JsonNode payload = sender.about(note).get(0).payload();
        assertThat(payload.get("note_id").asText()).isEqualTo(note.toString());
        assertThat(Instant.parse(payload.get("fire_at").asText())).isEqualTo(fireAt);
        assertThat(payload.get("title").asText()).isEqualTo("Call mum");
        assertThat(pushSentAt(note).toInstant()).isEqualTo(start.plus(Duration.ofMinutes(2)));

        // The next runs send nothing more.
        moveClock(Duration.ofMinutes(3));
        job.pushDue();
        job.run();
        assertThat(sender.about(note)).hasSize(2);
        assertThat(pushSentAt(note).toInstant()).isEqualTo(start.plus(Duration.ofMinutes(2)));
    }

    @Test
    void aTrashedNoteIsSkippedAndPushedOnceRestored() throws Exception {
        Account a = account();
        subscribe(a);
        Pushed p = noteWithReminder(a, "Trash me", start.plus(Duration.ofMinutes(1)));
        push(a, noteRow(p.note(), p.version(), start, Instant.parse("2025-03-02T08:00:00Z")));

        moveClock(Duration.ofMinutes(2));
        job.pushDue();
        assertThat(sender.about(p.note())).isEmpty();
        assertThat(pushSentAt(p.note())).isNull();

        // Restored: the reminder comes back.
        push(a, noteRow(p.note(), p.version(), null, Instant.parse("2025-03-03T08:00:00Z")));
        job.pushDue();
        assertThat(sender.about(p.note())).hasSize(1);
        assertThat(pushSentAt(p.note())).isNotNull();
    }

    @Test
    void aDismissedReminderIsNotPushed() throws Exception {
        Account a = account();
        subscribe(a);
        Instant fireAt = start.plus(Duration.ofMinutes(1));
        UUID note = noteWithReminder(a, "Dismissed", fireAt).note();
        push(a, reminderRow(note, fireAt, null, start, Instant.parse("2025-03-02T08:00:00Z")));

        moveClock(Duration.ofMinutes(2));
        job.pushDue();

        assertThat(sender.about(note)).isEmpty();
        assertThat(pushSentAt(note)).isNull();
    }

    @Test
    void movingTheTimeOwesANewPushAndMarkingItFiredDoesNot() throws Exception {
        Account a = account();
        subscribe(a);
        Instant first = start.plus(Duration.ofMinutes(1));
        UUID note = noteWithReminder(a, "Move me", first).note();
        moveClock(Duration.ofMinutes(2));
        job.pushDue();
        assertThat(sender.about(note)).hasSize(1);

        // The laptop's timer fired too: same time, last_fired_at set. Nothing more to
        // send.
        push(a, reminderRow(note, first, start.plus(Duration.ofMinutes(1)), null,
                Instant.parse("2025-03-02T08:00:00Z")));
        assertThat(pushSentAt(note)).isNotNull();
        job.pushDue();
        assertThat(sender.about(note)).hasSize(1);

        // Moved to a new time: owed again, and sent once that time comes.
        Instant second = start.plus(Duration.ofMinutes(10));
        push(a, reminderRow(note, second, null, null, Instant.parse("2025-03-03T08:00:00Z")));
        assertThat(pushSentAt(note)).isNull();
        job.pushDue();
        assertThat(sender.about(note)).hasSize(1);
        moveClock(Duration.ofMinutes(11));
        job.pushDue();
        assertThat(sender.about(note)).hasSize(2);
        assertThat(Instant.parse(sender.about(note).get(1).payload().get("fire_at").asText())).isEqualTo(second);
    }

    @Test
    void aGoneSubscriptionIsRemovedAndAFailedSendDoesNotStopTheOthers() throws Exception {
        Account laptop = account();
        Account desktop = secondDevice(laptop);
        String gone = subscribe(laptop);
        String working = subscribe(desktop);
        sender.status.put(gone, 410);
        UUID first = noteWithReminder(laptop, "One", start.plus(Duration.ofMinutes(1))).note();

        moveClock(Duration.ofMinutes(2));
        job.pushDue();

        assertThat(sender.about(first)).extracting(Sent::endpoint).containsExactlyInAnyOrder(gone, working);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM web_push_subscriptions WHERE endpoint = ?",
                Integer.class, gone)).isZero();
        assertThat(pushSentAt(first)).isNotNull();

        // A push service that can't be reached: the reminder is still marked, so it
        // isn't retried forever.
        sender.failure.put(working, new java.io.IOException("unreachable"));
        UUID second = noteWithReminder(laptop, "Two", start.plus(Duration.ofMinutes(3))).note();
        moveClock(Duration.ofMinutes(4));
        job.pushDue();
        assertThat(sender.about(second)).extracting(Sent::endpoint).containsExactly(working);
        assertThat(pushSentAt(second)).isNotNull();
    }

    @Test
    void aReminderWithNoSubscriptionIsStillMarkedSent() throws Exception {
        Account a = account();
        UUID note = noteWithReminder(a, "Nobody", start.plus(Duration.ofMinutes(1))).note();
        moveClock(Duration.ofMinutes(2));
        job.pushDue();
        assertThat(sender.about(note)).isEmpty();
        assertThat(pushSentAt(note)).isNotNull();
    }

    @Test
    void theJobLooksForDueRemindersEvery15SecondsInUtc() throws Exception {
        Method run = ReminderPushJob.class.getMethod("run");
        Scheduled scheduled = run.getAnnotation(Scheduled.class);
        assertThat(scheduled).isNotNull();
        assertThat(scheduled.zone()).isEqualTo("UTC");
        assertThat(scheduled.cron()).isEqualTo("${tracepad.push.cron:*/15 * * * * *}");
    }

    // ---- the endpoints ----

    @Test
    void theVapidKeyIsThePublicKey() throws Exception {
        Account a = account();
        MvcResult r = mvc.perform(get("/push/vapid-key").header(HttpHeaders.AUTHORIZATION, "Bearer " + a.token()))
                .andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(json.readTree(r.getResponse().getContentAsString()).get("public_key").asText())
                .isEqualTo(PUBLIC_KEY);
        assertThat(r.getResponse().getContentAsString()).doesNotContain(PRIVATE_KEY);
    }

    @Test
    void theEndpointsNeedASignedInUser() throws Exception {
        assertThat(mvc.perform(get("/push/vapid-key")).andReturn().getResponse().getStatus()).isEqualTo(401);
        MvcResult r = mvc.perform(post("/push/subscriptions").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(401);
        assertThat(json.readTree(r.getResponse().getContentAsString()).get("code").asText()).isEqualTo("unauthorized");
    }

    @Test
    void subscribingAgainChangesNothingAndAnotherDeviceTakesTheEndpointOver() throws Exception {
        Account laptop = account();
        Account desktop = secondDevice(laptop);
        String endpoint = subscribe(laptop);
        UUID id = jdbc.queryForObject("SELECT id FROM web_push_subscriptions WHERE endpoint = ?", UUID.class,
                endpoint);

        MvcResult again = postSubscription(laptop, laptop.deviceId(), endpoint,
                "BNcRdreALRFXTkOOUHK1EtK2wtaz5Ry4YfYCA_0QTpQtUbVlUls0VJXg7A8u-Ts1XbjhazAkj7I99e8QcYP7DkM",
                "tBHItJI5svbpez7KI4CCXg");
        assertThat(again.getResponse().getStatus()).isEqualTo(204);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM web_push_subscriptions WHERE endpoint = ?",
                Integer.class, endpoint)).isEqualTo(1);

        MvcResult moved = postSubscription(desktop, desktop.deviceId(), endpoint, "BNewKey", "newAuth");
        assertThat(moved.getResponse().getStatus()).isEqualTo(204);
        Map<String, Object> saved = jdbc.queryForMap(
                "SELECT id, device_id, p256dh, auth FROM web_push_subscriptions WHERE endpoint = ?", endpoint);
        assertThat(saved.get("id")).isEqualTo(id);
        assertThat(saved.get("device_id")).isEqualTo(desktop.deviceId());
        assertThat(saved.get("p256dh")).isEqualTo("BNewKey");
        assertThat(saved.get("auth")).isEqualTo("newAuth");
    }

    @Test
    void anotherUsersDeviceIsRefused() throws Exception {
        Account a = account();
        Account other = account();
        MvcResult r = postSubscription(a, other.deviceId(), "https://push.example.test/" + UUID.randomUUID(),
                "BKey", "auth");
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        JsonNode body = json.readTree(r.getResponse().getContentAsString());
        assertThat(body.get("code").asText()).isEqualTo("validation_failed");
        assertThat(body.get("detail").asText()).isEqualTo("This device is not registered.");
        assertThat(r.getResponse().getContentAsString()).doesNotContain(other.deviceId().toString());
    }

    @Test
    void aBadSubscriptionIsAValidationProblem() throws Exception {
        Account a = account();
        MvcResult http = postSubscription(a, a.deviceId(), "http://push.example.test/x", "BKey", "auth");
        assertThat(http.getResponse().getStatus()).isEqualTo(400);
        assertThat(http.getResponse().getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        JsonNode body = json.readTree(http.getResponse().getContentAsString());
        assertThat(body.get("code").asText()).isEqualTo("validation_failed");
        assertThat(body.get("detail").asText()).isEqualTo("The push address is not valid.");

        MvcResult noKeys = mvc.perform(post("/push/subscriptions").contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + a.token())
                .content("{\"device_id\":\"%s\",\"endpoint\":\"https://push.example.test/y\"}"
                        .formatted(a.deviceId())))
                .andReturn();
        assertThat(noKeys.getResponse().getStatus()).isEqualTo(400);
        assertThat(json.readTree(noKeys.getResponse().getContentAsString()).get("detail").asText())
                .isEqualTo("The subscription keys are missing.");

        MvcResult badKey = postSubscription(a, a.deviceId(), "https://push.example.test/z", "not a key!", "auth");
        assertThat(badKey.getResponse().getStatus()).isEqualTo(400);
        assertThat(json.readTree(badKey.getResponse().getContentAsString()).get("detail").asText())
                .isEqualTo("The subscription keys are not valid.");
    }

    @Test
    void aSubscriptionGoesWithItsDevice() throws Exception {
        Account a = account();
        String endpoint = subscribe(a);
        jdbc.update("DELETE FROM devices WHERE id = ?", a.deviceId());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM web_push_subscriptions WHERE endpoint = ?",
                Integer.class, endpoint)).isZero();
    }

    /**
     * Builds VAPID-style keys: base64url P-256 points, as browsers and web-push use
     * them.
     */
    static final class VapidKeys {
        static KeyPair newPair() {
            try {
                KeyPairGenerator gen = KeyPairGenerator.getInstance("EC");
                gen.initialize(new ECGenParameterSpec("secp256r1"));
                return gen.generateKeyPair();
            } catch (java.security.GeneralSecurityException e) {
                throw new IllegalStateException(e);
            }
        }

        /** The uncompressed point: 0x04, then x and y, 32 bytes each. */
        static String publicKey(KeyPair pair) {
            ECPublicKey key = (ECPublicKey) pair.getPublic();
            byte[] out = new byte[65];
            out[0] = 4;
            copy32(key.getW().getAffineX().toByteArray(), out, 1);
            copy32(key.getW().getAffineY().toByteArray(), out, 33);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(out);
        }

        static String privateKey(KeyPair pair) {
            byte[] out = new byte[32];
            copy32(((ECPrivateKey) pair.getPrivate()).getS().toByteArray(), out, 0);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(out);
        }

        private static void copy32(byte[] big, byte[] out, int at) {
            int len = Math.min(big.length, 32);
            System.arraycopy(big, big.length - len, out, at + 32 - len, len);
        }
    }
}
