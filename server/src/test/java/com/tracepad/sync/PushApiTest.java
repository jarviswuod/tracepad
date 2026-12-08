package com.tracepad.sync;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * POST /sync/push: idempotency, batch limit, ownership, "later wins" and the
 * entity tables.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class PushApiTest {
    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("tracepad_test").withUsername("tracepad").withPassword("tracepad");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;

    private final ObjectMapper json = new ObjectMapper();

    /** A signed-in user with one device. */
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

    /** A second device for the same user, made by logging in again. */
    private Account secondDevice(Account a) throws Exception {
        UUID device = UUID.randomUUID();
        String email = jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, a.userId());
        MvcResult r = mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
                {"email":"%s","password":"correct horse","device_id":"%s","device_name":"Phone","platform":"android"}
                """.formatted(email, device))).andReturn();
        return new Account(a.userId(), device,
                json.readTree(r.getResponse().getContentAsString()).get("access_token").asText());
    }

    private static String now() {
        return OffsetDateTime.now().toString();
    }

    private ObjectNode row(UUID rowId, String type, UUID entityId, String op, ObjectNode payload, String clientAt) {
        ObjectNode row = json.createObjectNode();
        row.put("id", rowId.toString());
        row.put("entity_type", type);
        row.put("entity_id", entityId.toString());
        row.put("op", op);
        row.set("payload", payload);
        row.put("client_at", clientAt);
        return row;
    }

    private ObjectNode notePayload(UUID id, UUID currentVersion, boolean pinned, String at) {
        ObjectNode p = json.createObjectNode();
        p.put("id", id.toString());
        if (currentVersion == null) {
            p.putNull("current_version_id");
        } else {
            p.put("current_version_id", currentVersion.toString());
        }
        p.put("is_pinned", pinned);
        p.put("is_archived", false);
        p.putNull("color");
        p.putNull("trashed_at");
        p.put("created_at", "2025-03-01T08:00:00Z");
        p.put("updated_at", at);
        return p;
    }

    private ObjectNode noteRow(UUID id, UUID currentVersion, boolean pinned, String at) {
        return row(UUID.randomUUID(), "note", id, "update", notePayload(id, currentVersion, pinned, at), at);
    }

    private ObjectNode versionPayload(UUID id, UUID noteId, UUID parent, UUID device, String body) {
        ObjectNode p = json.createObjectNode();
        p.put("id", id.toString());
        p.put("note_id", noteId.toString());
        if (parent == null) {
            p.putNull("parent_version_id");
        } else {
            p.put("parent_version_id", parent.toString());
        }
        p.put("device_id", device.toString());
        p.put("kind", "text");
        p.put("title", "T");
        p.put("body", body);
        p.putNull("checklist_items");
        p.put("created_at", "2025-03-01T08:00:00Z");
        return p;
    }

    private ObjectNode versionRow(UUID id, UUID noteId, UUID parent, UUID device, String body) {
        return row(UUID.randomUUID(), "version", id, "create", versionPayload(id, noteId, parent, device, body),
                "2025-03-01T08:00:00Z");
    }

    private ObjectNode labelRow(UUID id, String name, String at, String op) {
        ObjectNode p = json.createObjectNode();
        p.put("id", id.toString());
        p.put("name", name);
        p.put("updated_at", at);
        return row(UUID.randomUUID(), "label", id, op, p, at);
    }

    private ObjectNode noteLabelRow(UUID noteId, UUID labelId, boolean removed, String at) {
        ObjectNode p = json.createObjectNode();
        p.put("note_id", noteId.toString());
        p.put("label_id", labelId.toString());
        p.put("is_removed", removed);
        p.put("updated_at", at);
        return row(UUID.randomUUID(), "note_label", noteId, "update", p, at);
    }

    private ObjectNode tickRow(UUID noteId, UUID itemId, boolean ticked, String at) {
        ObjectNode p = json.createObjectNode();
        p.put("note_id", noteId.toString());
        p.put("item_id", itemId.toString());
        p.put("ticked", ticked);
        p.put("updated_at", at);
        return row(UUID.randomUUID(), "tick", noteId, "update", p, at);
    }

    private ObjectNode reminderRow(UUID noteId, String interval, String op) {
        ObjectNode p = json.createObjectNode();
        p.put("note_id", noteId.toString());
        p.put("fire_at", "2030-01-01T09:00:00Z");
        if (interval == null) {
            p.putNull("repeat_interval");
        } else {
            p.put("repeat_interval", interval);
        }
        p.putNull("last_fired_at");
        p.putNull("dismissed_at");
        p.put("updated_at", "2025-03-01T08:03:00Z");
        return row(UUID.randomUUID(), "reminder", noteId, op, p, "2025-03-01T08:03:00Z");
    }

    private ObjectNode historyRow(UUID id, UUID noteId, UUID device) {
        ObjectNode p = json.createObjectNode();
        p.put("id", id.toString());
        p.put("note_id", noteId.toString());
        p.put("device_id", device.toString());
        p.put("type", "pinned");
        p.putNull("payload");
        p.put("occurred_at", "2025-03-01T08:04:00Z");
        return row(UUID.randomUUID(), "history", id, "create", p, "2025-03-01T08:04:00Z");
    }

    private MvcResult push(Account a, ObjectNode... rows) throws Exception {
        return pushList(a, a.deviceId(), List.of(rows));
    }

    private MvcResult pushList(Account a, UUID device, List<ObjectNode> rows) throws Exception {
        ObjectNode body = json.createObjectNode();
        body.put("device_id", device.toString());
        ArrayNode array = body.putArray("rows");
        rows.forEach(array::add);
        var request = post("/sync/push").contentType(MediaType.APPLICATION_JSON).content(body.toString());
        if (a != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + a.token());
        }
        return mvc.perform(request).andReturn();
    }

    private JsonNode body(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString());
    }

    private JsonNode ok(MvcResult r) throws Exception {
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        return body(r);
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private static String id(JsonNode row) {
        return row.get("id").asText();
    }

    // ---- accepted and idempotent ----

    @Test
    void aNewNoteWithItsVersionIsAcceptedAndStored() throws Exception {
        Account a = account();
        UUID note = UUID.randomUUID();
        UUID version = UUID.randomUUID();
        ObjectNode v = versionRow(version, note, null, a.deviceId(), "Milk");
        ObjectNode n = noteRow(note, version, false, "2025-03-01T08:00:00Z");

        JsonNode res = ok(push(a, v, n));

        assertThat(res.get("rejected")).isEmpty();
        assertThat(res.get("conflicts")).isEmpty();
        assertThat(res.get("accepted")).hasSize(2);
        assertThat(id(res.at("/accepted/0"))).isEqualTo(id(v));
        assertThat(id(res.at("/accepted/1"))).isEqualTo(id(n));
        // Seq numbers follow the request order, though the note was written first.
        assertThat(res.at("/accepted/1/seq").asLong()).isGreaterThan(res.at("/accepted/0/seq").asLong());
        assertThat(jdbc.queryForObject("SELECT user_id FROM notes WHERE id = ?", UUID.class, note))
                .isEqualTo(a.userId());
        assertThat(jdbc.queryForObject("SELECT current_version_id FROM notes WHERE id = ?", UUID.class, note))
                .isEqualTo(version);
        assertThat(jdbc.queryForObject("SELECT body FROM note_versions WHERE id = ?", String.class, version))
                .isEqualTo("Milk");
        assertThat(count("SELECT count(*) FROM change_log WHERE user_id = ?", a.userId())).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT device_id FROM change_log WHERE row_id = ?", UUID.class,
                UUID.fromString(id(v)))).isEqualTo(a.deviceId());
    }

    @Test
    void pushingTheSameRowsTwiceChangesNothingAndAnswersWithTheFirstSeq() throws Exception {
        Account a = account();
        UUID note = UUID.randomUUID();
        UUID version = UUID.randomUUID();
        UUID label = UUID.randomUUID();
        ObjectNode[] rows = { versionRow(version, note, null, a.deviceId(), "Milk"),
                noteRow(note, version, true, "2025-03-01T08:00:00Z"),
                labelRow(label, "Home-" + label, "2025-03-01T08:01:00Z", "create"),
                noteLabelRow(note, label, false, "2025-03-01T08:01:05Z"),
                tickRow(note, UUID.randomUUID(), true, "2025-03-01T08:02:00Z"),
                reminderRow(note, null, "create"), historyRow(UUID.randomUUID(), note, a.deviceId()) };
        JsonNode first = ok(push(a, rows));
        int logRows = count("SELECT count(*) FROM change_log WHERE user_id = ?", a.userId());
        OffsetDateTime stamp = jdbc.queryForObject("SELECT server_updated_at FROM notes WHERE id = ?",
                OffsetDateTime.class, note);

        JsonNode second = ok(push(a, rows));

        assertThat(second).isEqualTo(first);
        assertThat(count("SELECT count(*) FROM change_log WHERE user_id = ?", a.userId())).isEqualTo(logRows);
        assertThat(count("SELECT count(*) FROM note_versions WHERE note_id = ?", note)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM history_events WHERE note_id = ?", note)).isEqualTo(1);
        // A repeated row is not applied again.
        assertThat(jdbc.queryForObject("SELECT server_updated_at FROM notes WHERE id = ?", OffsetDateTime.class, note))
                .isEqualTo(stamp);
    }

    @Test
    void theSameRowTwiceInOneBatchIsLoggedOnce() throws Exception {
        Account a = account();
        ObjectNode label = labelRow(UUID.randomUUID(), "Twice-" + UUID.randomUUID(), now(), "create");

        JsonNode res = ok(push(a, label, label));

        assertThat(res.get("accepted")).hasSize(2);
        assertThat(res.at("/accepted/0")).isEqualTo(res.at("/accepted/1"));
        assertThat(count("SELECT count(*) FROM change_log WHERE row_id = ?", UUID.fromString(id(label)))).isEqualTo(1);
    }

    @Test
    void aBadRowIsRejectedAndTheRowsAroundItAreStillAccepted() throws Exception {
        Account a = account();
        ObjectNode good1 = labelRow(UUID.randomUUID(), "One-" + UUID.randomUUID(), now(), "create");
        ObjectNode bad = labelRow(UUID.randomUUID(), "  ", now(), "create");
        ObjectNode good2 = labelRow(UUID.randomUUID(), "Two-" + UUID.randomUUID(), now(), "create");

        JsonNode res = ok(push(a, good1, bad, good2));

        assertThat(res.get("accepted")).hasSize(2);
        assertThat(id(res.at("/accepted/0"))).isEqualTo(id(good1));
        assertThat(id(res.at("/accepted/1"))).isEqualTo(id(good2));
        assertThat(res.get("rejected")).hasSize(1);
        assertThat(id(res.at("/rejected/0"))).isEqualTo(id(bad));
        assertThat(res.at("/rejected/0/code").asText()).isEqualTo("validation_failed");
        assertThat(res.at("/rejected/0/message").asText()).isEqualTo("label.name must not be empty");
        // The rejected row is not in the log, so the device can send it again.
        assertThat(count("SELECT count(*) FROM change_log WHERE row_id = ?", UUID.fromString(id(bad)))).isZero();
    }

    @Test
    void aNoteWhoseVersionDoesNotExistIsRejectedWithoutBreakingTheBatch() throws Exception {
        Account a = account();
        UUID note = UUID.randomUUID();
        ObjectNode orphan = noteRow(note, UUID.randomUUID(), false, now());
        ObjectNode label = labelRow(UUID.randomUUID(), "Fine-" + UUID.randomUUID(), now(), "create");

        JsonNode res = ok(push(a, orphan, label));

        assertThat(res.get("accepted")).hasSize(1);
        assertThat(id(res.at("/rejected/0"))).isEqualTo(id(orphan));
        assertThat(count("SELECT count(*) FROM notes WHERE id = ?", note)).isZero();
    }

    @Test
    void aChildVersionKeepsItsParentLink() throws Exception {
        Account a = account();
        UUID note = UUID.randomUUID();
        UUID v1 = UUID.randomUUID();
        UUID v2 = UUID.randomUUID();

        JsonNode res = ok(push(a, versionRow(v1, note, null, a.deviceId(), "a"),
                versionRow(v2, note, v1, a.deviceId(), "ab"), noteRow(note, v2, false, now())));

        assertThat(res.get("rejected")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT parent_version_id FROM note_versions WHERE id = ?", UUID.class, v2))
                .isEqualTo(v1);
    }

    @Test
    void aVersionIsNeverChangedByASecondRow() throws Exception {
        Account a = account();
        UUID note = UUID.randomUUID();
        UUID version = UUID.randomUUID();
        ok(push(a, noteRow(note, null, false, now()), versionRow(version, note, null, a.deviceId(), "first")));

        JsonNode res = ok(push(a, versionRow(version, note, null, a.deviceId(), "changed")));

        assertThat(res.get("accepted")).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT body FROM note_versions WHERE id = ?", String.class, version))
                .isEqualTo("first");
    }

    @Test
    void checklistItemsAndRepeatIntervalAreStored() throws Exception {
        Account a = account();
        UUID note = UUID.randomUUID();
        UUID version = UUID.randomUUID();
        ObjectNode v = versionRow(version, note, null, a.deviceId(), null);
        ObjectNode payload = (ObjectNode) v.get("payload");
        payload.put("kind", "checklist");
        payload.putArray("checklist_items").addObject().put("id", UUID.randomUUID().toString()).put("text", "Eggs")
                .put("position", 0);

        JsonNode res = ok(push(a, noteRow(note, version, false, now()), v, reminderRow(note, "P1D", "create")));

        assertThat(res.get("rejected")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT checklist_items->0->>'text' FROM note_versions WHERE id = ?",
                String.class, version)).isEqualTo("Eggs");
        assertThat(jdbc.queryForObject("SELECT repeat_interval = interval '1 day' FROM reminders WHERE note_id = ?",
                Boolean.class, note)).isTrue();
        assertThat(jdbc.queryForObject("SELECT user_id FROM reminders WHERE note_id = ?", UUID.class, note))
                .isEqualTo(a.userId());
    }

    // ---- server time ----

    @Test
    void serverTimesComeFromTheServerNotTheDevice() throws Exception {
        Account a = account();
        UUID note = UUID.randomUUID();
        UUID version = UUID.randomUUID();
        // The device clock says 2025. The server clock is now.
        ObjectNode v = versionRow(version, note, null, a.deviceId(), "x");
        ObjectNode n = noteRow(note, version, false, "2025-03-01T08:00:00Z");
        OffsetDateTime before = OffsetDateTime.now().minusSeconds(5);

        ok(push(a, v, n));

        OffsetDateTime after = OffsetDateTime.now().plusSeconds(5);
        OffsetDateTime serverUpdated = jdbc.queryForObject("SELECT server_updated_at FROM notes WHERE id = ?",
                OffsetDateTime.class, note);
        OffsetDateTime received = jdbc.queryForObject("SELECT received_at FROM note_versions WHERE id = ?",
                OffsetDateTime.class, version);
        OffsetDateTime logged = jdbc.queryForObject("SELECT received_at FROM change_log WHERE row_id = ?",
                OffsetDateTime.class, UUID.fromString(id(n)));
        for (OffsetDateTime t : List.of(serverUpdated, received, logged)) {
            assertThat(t).isAfter(before).isBefore(after);
        }
        assertThat(jdbc.queryForObject("SELECT client_at FROM change_log WHERE row_id = ?", OffsetDateTime.class,
                UUID.fromString(id(n)))).isEqualTo(OffsetDateTime.parse("2025-03-01T08:00:00Z"));
        assertThat(jdbc.queryForObject("SELECT updated_at FROM notes WHERE id = ?", OffsetDateTime.class, note))
                .isEqualTo(OffsetDateTime.parse("2025-03-01T08:00:00Z"));
    }

    @Test
    void aPushRecordsWhenTheDeviceLastPushed() throws Exception {
        Account a = account();
        ok(push(a, labelRow(UUID.randomUUID(), "Seen-" + UUID.randomUUID(), now(), "create")));
        assertThat(jdbc.queryForObject("SELECT last_push_at IS NOT NULL FROM sync_state WHERE device_id = ?",
                Boolean.class, a.deviceId())).isTrue();
        assertThat(jdbc.queryForObject("SELECT last_pulled_seq FROM sync_state WHERE device_id = ?", Long.class,
                a.deviceId())).isZero();
    }

    // ---- later wins ----

    @Test
    void theLaterPushWinsForPinEvenWhenItsClockIsOlder() throws Exception {
        Account laptop = account();
        Account phone = secondDevice(laptop);
        UUID note = UUID.randomUUID();
        ok(push(laptop, noteRow(note, null, false, "2025-03-01T08:00:00Z")));
        ok(push(laptop, noteRow(note, null, true, "2025-03-01T09:00:00Z")));
        OffsetDateTime pinnedAt = jdbc.queryForObject("SELECT server_updated_at FROM notes WHERE id = ?",
                OffsetDateTime.class, note);
        assertThat(jdbc.queryForObject("SELECT is_pinned FROM notes WHERE id = ?", Boolean.class, note)).isTrue();

        // The phone was offline. Its unpin is stamped earlier but reaches the server
        // later.
        ok(push(phone, noteRow(note, null, false, "2025-03-01T08:30:00Z")));

        assertThat(jdbc.queryForObject("SELECT is_pinned FROM notes WHERE id = ?", Boolean.class, note)).isFalse();
        assertThat(jdbc.queryForObject("SELECT server_updated_at FROM notes WHERE id = ?", OffsetDateTime.class, note))
                .isAfter(pinnedAt);
        assertThat(count("SELECT count(*) FROM change_log WHERE entity_id = ?", note)).isEqualTo(3);
    }

    @Test
    void theLaterPushWinsForLabelNamesAndLabelLinks() throws Exception {
        Account laptop = account();
        Account phone = secondDevice(laptop);
        UUID note = UUID.randomUUID();
        UUID label = UUID.randomUUID();
        String name = "Work-" + label;
        ok(push(laptop, noteRow(note, null, false, now()), labelRow(label, name, "2025-03-01T08:00:00Z", "create"),
                noteLabelRow(note, label, false, "2025-03-01T08:00:00Z")));

        ok(push(phone, labelRow(label, name + "-renamed", "2025-03-01T07:00:00Z", "update"),
                noteLabelRow(note, label, true, "2025-03-01T07:00:00Z")));

        assertThat(jdbc.queryForObject("SELECT name FROM labels WHERE id = ?", String.class, label))
                .isEqualTo(name + "-renamed");
        assertThat(jdbc.queryForObject("SELECT is_removed FROM note_labels WHERE note_id = ?", Boolean.class, note))
                .isTrue();

        ok(push(laptop, noteLabelRow(note, label, false, "2025-03-01T06:00:00Z")));
        assertThat(jdbc.queryForObject("SELECT is_removed FROM note_labels WHERE note_id = ?", Boolean.class, note))
                .isFalse();
        assertThat(count("SELECT count(*) FROM note_labels WHERE note_id = ?", note)).isEqualTo(1);
    }

    @Test
    void theLaterTickWins() throws Exception {
        Account a = account();
        UUID note = UUID.randomUUID();
        UUID item = UUID.randomUUID();
        ok(push(a, noteRow(note, null, false, now()), tickRow(note, item, true, now())));
        ok(push(a, tickRow(note, item, false, "2025-01-01T00:00:00Z")));
        assertThat(jdbc.queryForObject("SELECT ticked FROM checklist_ticks WHERE note_id = ?", Boolean.class, note))
                .isFalse();
        assertThat(count("SELECT count(*) FROM checklist_ticks WHERE note_id = ?", note)).isEqualTo(1);
    }

    // ---- delete and purge ----

    @Test
    void deletingALabelUnlinksItFromItsNotesAndKeepsTheNotes() throws Exception {
        Account a = account();
        UUID note = UUID.randomUUID();
        UUID label = UUID.randomUUID();
        ok(push(a, noteRow(note, null, false, now()), labelRow(label, "Gone-" + label, now(), "create"),
                noteLabelRow(note, label, false, now())));

        JsonNode res = ok(push(a, labelRow(label, "x", now(), "delete")));

        assertThat(res.get("accepted")).hasSize(1);
        assertThat(count("SELECT count(*) FROM labels WHERE id = ?", label)).isZero();
        assertThat(count("SELECT count(*) FROM note_labels WHERE note_id = ?", note)).isZero();
        assertThat(count("SELECT count(*) FROM notes WHERE id = ?", note)).isEqualTo(1);
    }

    @Test
    void aReminderCanBeRemoved() throws Exception {
        Account a = account();
        UUID note = UUID.randomUUID();
        ok(push(a, noteRow(note, null, false, now()), reminderRow(note, null, "create")));
        assertThat(count("SELECT count(*) FROM reminders WHERE note_id = ?", note)).isEqualTo(1);
        ok(push(a, reminderRow(note, null, "delete")));
        assertThat(count("SELECT count(*) FROM reminders WHERE note_id = ?", note)).isZero();
    }

    @Test
    void deleteForeverRemovesTheNoteAndEverythingOnItAndLeavesATombstone() throws Exception {
        Account a = account();
        UUID note = UUID.randomUUID();
        UUID version = UUID.randomUUID();
        ok(push(a, versionRow(version, note, null, a.deviceId(), "bye"), noteRow(note, version, false, now()),
                reminderRow(note, null, "create"), historyRow(UUID.randomUUID(), note, a.deviceId())));
        ObjectNode purge = row(UUID.randomUUID(), "note", note, "purge", json.createObjectNode(), now());

        JsonNode res = ok(push(a, purge));

        long seq = res.at("/accepted/0/seq").asLong();
        assertThat(count("SELECT count(*) FROM notes WHERE id = ?", note)).isZero();
        assertThat(count("SELECT count(*) FROM note_versions WHERE note_id = ?", note)).isZero();
        assertThat(count("SELECT count(*) FROM reminders WHERE note_id = ?", note)).isZero();
        assertThat(count("SELECT count(*) FROM history_events WHERE note_id = ?", note)).isZero();
        assertThat(jdbc.queryForObject("SELECT seq FROM tombstones WHERE entity_id = ?", Long.class, note))
                .isEqualTo(seq);
        assertThat(jdbc.queryForObject("SELECT user_id FROM tombstones WHERE entity_id = ?", UUID.class, note))
                .isEqualTo(a.userId());
        // The log keeps the purge row for other devices to pull.
        assertThat(count("SELECT count(*) FROM change_log WHERE entity_id = ? AND op = 'purge'", note)).isEqualTo(1);
    }

    // ---- batch limit and request errors ----

    @Test
    void aBatchOf100RowsIsAccepted() throws Exception {
        Account a = account();
        UUID note = UUID.randomUUID();
        List<ObjectNode> rows = new ArrayList<>();
        rows.add(noteRow(note, null, false, now()));
        for (int i = 1; i < 100; i++) {
            rows.add(tickRow(note, UUID.randomUUID(), true, now()));
        }
        JsonNode res = ok(pushList(a, a.deviceId(), rows));
        assertThat(res.get("accepted")).hasSize(100);
        assertThat(res.get("rejected")).isEmpty();
    }

    @Test
    void moreThan100RowsAreRefusedAndNothingIsStored() throws Exception {
        Account a = account();
        List<ObjectNode> rows = new ArrayList<>();
        for (int i = 0; i < 101; i++) {
            rows.add(labelRow(UUID.randomUUID(), "Many-" + UUID.randomUUID(), now(), "create"));
        }
        MvcResult r = pushList(a, a.deviceId(), rows);
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(r.getResponse().getContentType()).startsWith("application/problem+json");
        assertThat(body(r).get("code").asText()).isEqualTo("validation_failed");
        assertThat(body(r).get("detail").asText()).isEqualTo("Send between 1 and 100 rows.");
        assertThat(count("SELECT count(*) FROM change_log WHERE user_id = ?", a.userId())).isZero();
        assertThat(count("SELECT count(*) FROM labels WHERE user_id = ?", a.userId())).isZero();
    }

    @Test
    void anEmptyBatchIsRefused() throws Exception {
        Account a = account();
        MvcResult r = pushList(a, a.deviceId(), List.of());
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(body(r).get("code").asText()).isEqualTo("validation_failed");
    }

    @Test
    void aMalformedRowIsRefusedWithAProblemBody() throws Exception {
        Account a = account();
        ObjectNode bad = labelRow(UUID.randomUUID(), "x", now(), "create");
        bad.put("entity_type", "banana");
        MvcResult r = push(a, bad);
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(body(r).get("code").asText()).isEqualTo("validation_failed");
        assertThat(r.getResponse().getContentAsString()).doesNotContain("banana");
    }

    @Test
    void withoutAnAccessTokenTheAnswerIs401() throws Exception {
        Account a = account();
        MvcResult r = pushList(null, a.deviceId(), List.of(labelRow(UUID.randomUUID(), "x", now(), "create")));
        assertThat(r.getResponse().getStatus()).isEqualTo(401);
        assertThat(body(r).get("code").asText()).isEqualTo("unauthorized");
    }

    @Test
    void aDeletedAccountCannotPush() throws Exception {
        Account a = account();
        jdbc.update("UPDATE users SET deleted_at = now() WHERE id = ?", a.userId());
        MvcResult r = push(a, labelRow(UUID.randomUUID(), "x", now(), "create"));
        assertThat(r.getResponse().getStatus()).isEqualTo(401);
        assertThat(body(r).get("code").asText()).isEqualTo("account_deleted");
    }

    @Test
    void aDeviceThatIsNotTheUsersIsRefused() throws Exception {
        Account a = account();
        Account other = account();
        MvcResult r = pushList(a, other.deviceId(), List.of(labelRow(UUID.randomUUID(), "x", now(), "create")));
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(body(r).get("code").asText()).isEqualTo("validation_failed");
        assertThat(count("SELECT count(*) FROM change_log WHERE user_id = ?", a.userId())).isZero();
        MvcResult unknown = pushList(a, UUID.randomUUID(), List.of(labelRow(UUID.randomUUID(), "x", now(), "create")));
        assertThat(unknown.getResponse().getStatus()).isEqualTo(400);
    }

    // ---- only the signed-in user's own data ----

    @Test
    void anotherUsersNoteIsRefusedForEveryKindOfRow() throws Exception {
        Account owner = account();
        Account intruder = account();
        UUID note = UUID.randomUUID();
        UUID version = UUID.randomUUID();
        UUID label = UUID.randomUUID();
        ok(push(owner, versionRow(version, note, null, owner.deviceId(), "private"),
                noteRow(note, version, false, now()),
                labelRow(label, "Mine-" + label, now(), "create")));
        UUID ownerLabelLink = label;

        ObjectNode takeOver = noteRow(note, null, true, now());
        ObjectNode newVersion = versionRow(UUID.randomUUID(), note, version, intruder.deviceId(), "injected");
        ObjectNode tick = tickRow(note, UUID.randomUUID(), true, now());
        ObjectNode link = noteLabelRow(note, ownerLabelLink, false, now());
        ObjectNode reminder = reminderRow(note, null, "create");
        ObjectNode event = historyRow(UUID.randomUUID(), note, intruder.deviceId());
        ObjectNode purge = row(UUID.randomUUID(), "note", note, "purge", json.createObjectNode(), now());
        ObjectNode rename = labelRow(label, "Stolen", now(), "update");
        ObjectNode dropLabel = labelRow(label, "x", now(), "delete");
        ObjectNode ownVersionOnForeignNote = versionRow(UUID.randomUUID(), note, null, intruder.deviceId(), "x");

        JsonNode res = ok(push(intruder, takeOver, newVersion, tick, link, reminder, event, purge, rename, dropLabel,
                ownVersionOnForeignNote));

        assertThat(res.get("accepted")).isEmpty();
        assertThat(res.get("rejected")).hasSize(10);
        // Nothing about the owner's data changed, and the refused rows are not in the
        // log.
        assertThat(jdbc.queryForObject("SELECT is_pinned FROM notes WHERE id = ?", Boolean.class, note)).isFalse();
        assertThat(jdbc.queryForObject("SELECT user_id FROM notes WHERE id = ?", UUID.class, note))
                .isEqualTo(owner.userId());
        assertThat(count("SELECT count(*) FROM note_versions WHERE note_id = ?", note)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM checklist_ticks WHERE note_id = ?", note)).isZero();
        assertThat(count("SELECT count(*) FROM note_labels WHERE note_id = ?", note)).isZero();
        assertThat(count("SELECT count(*) FROM reminders WHERE note_id = ?", note)).isZero();
        assertThat(count("SELECT count(*) FROM history_events WHERE note_id = ?", note)).isZero();
        assertThat(count("SELECT count(*) FROM tombstones WHERE entity_id = ?", note)).isZero();
        assertThat(jdbc.queryForObject("SELECT name FROM labels WHERE id = ?", String.class, label))
                .isEqualTo("Mine-" + label);
        assertThat(count("SELECT count(*) FROM change_log WHERE user_id = ?", intruder.userId())).isZero();
        // The messages say nothing about the other account.
        assertThat(res.at("/rejected").toString()).doesNotContain(owner.userId().toString());
    }

    @Test
    void aRowIdAnotherUserAlreadyUsedIsRefusedWithoutRevealingItsSeq() throws Exception {
        Account owner = account();
        Account other = account();
        ObjectNode ownerRow = labelRow(UUID.randomUUID(), "Own-" + UUID.randomUUID(), now(), "create");
        ok(push(owner, ownerRow));
        ObjectNode copy = labelRow(UUID.randomUUID(), "Copy-" + UUID.randomUUID(), now(), "create");
        copy.put("id", id(ownerRow));

        JsonNode res = ok(push(other, copy));

        assertThat(res.get("accepted")).isEmpty();
        assertThat(res.get("rejected")).hasSize(1);
        assertThat(count("SELECT count(*) FROM labels WHERE user_id = ?", other.userId())).isZero();
    }

    @Test
    void twoUsersMayNotShareALabelId() throws Exception {
        Account owner = account();
        Account other = account();
        UUID label = UUID.randomUUID();
        ok(push(owner, labelRow(label, "Shared-" + label, now(), "create")));
        JsonNode res = ok(push(other, labelRow(label, "Mine", now(), "create")));
        assertThat(res.get("rejected")).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT user_id FROM labels WHERE id = ?", UUID.class, label))
                .isEqualTo(owner.userId());
    }

    // ---- rows the server can't take yet or at all ----

    @Test
    void aSecondLabelWithTheSameNameIsRejected() throws Exception {
        Account a = account();
        String name = "Dup-" + UUID.randomUUID();
        ok(push(a, labelRow(UUID.randomUUID(), name, now(), "create")));
        JsonNode res = ok(push(a, labelRow(UUID.randomUUID(), name.toUpperCase(), now(), "create")));
        assertThat(res.get("accepted")).isEmpty();
        assertThat(res.at("/rejected/0/code").asText()).isEqualTo("validation_failed");
    }

    @Test
    void aTickForANoteThatDoesNotExistIsRejected() throws Exception {
        Account a = account();
        JsonNode res = ok(push(a, tickRow(UUID.randomUUID(), UUID.randomUUID(), true, now())));
        assertThat(res.get("accepted")).isEmpty();
        assertThat(res.at("/rejected/0/message").asText()).isEqualTo("The note was not found.");
    }

    @Test
    void payloadFieldsAreChecked() throws Exception {
        Account a = account();
        UUID note = UUID.randomUUID();
        ObjectNode idMismatch = noteRow(note, null, false, now());
        ((ObjectNode) idMismatch.get("payload")).put("id", UUID.randomUUID().toString());
        ObjectNode missing = noteRow(UUID.randomUUID(), null, false, now());
        ((ObjectNode) missing.get("payload")).remove("is_pinned");
        ObjectNode badTime = noteRow(UUID.randomUUID(), null, false, "yesterday");
        badTime.put("client_at", now());
        ObjectNode updateVersion = versionRow(UUID.randomUUID(), note, null, a.deviceId(), "x");
        updateVersion.put("op", "update");
        ObjectNode badInterval = reminderRow(note, "every day", "create");

        JsonNode res = ok(push(a, idMismatch, missing, badTime, updateVersion, badInterval));

        assertThat(res.get("accepted")).isEmpty();
        assertThat(res.get("rejected")).hasSize(5);
        assertThat(res.at("/rejected/0/message").asText()).isEqualTo("note.id is not valid");
        assertThat(res.at("/rejected/1/message").asText()).isEqualTo("note.is_pinned is required");
        assertThat(res.at("/rejected/2/message").asText()).isEqualTo("note.updated_at is not valid");
        assertThat(res.at("/rejected/3/message").asText()).isEqualTo("A version can only be created.");
        assertThat(res.at("/rejected/4/message").asText()).isEqualTo("reminder.repeat_interval is not valid");
        assertThat(count("SELECT count(*) FROM change_log WHERE user_id = ?", a.userId())).isZero();
    }

    @Test
    void aDraftWithoutItsFieldsAndConflictCreatesAreRejected() throws Exception {
        Account a = account();
        UUID note = UUID.randomUUID();
        ObjectNode draft = row(UUID.randomUUID(), "draft", note, "update", json.createObjectNode(), now());
        ObjectNode conflict = row(UUID.randomUUID(), "conflict", UUID.randomUUID(), "create", json.createObjectNode(),
                now());
        JsonNode res = ok(push(a, draft, conflict));
        assertThat(res.get("accepted")).isEmpty();
        assertThat(res.get("rejected")).hasSize(2);
    }
}
