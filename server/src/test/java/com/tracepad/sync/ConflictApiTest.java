package com.tracepad.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;
import java.util.UUID;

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
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Conflicts through POST /sync/push and GET /sync/pull: detection by server
 * receive order,
 * three devices, no conflict for pin, labels or ticks, the badge following more
 * edits, the
 * later pick winning, and an edit that arrives after a trash.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class ConflictApiTest {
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

        private record Device(UUID userId, UUID id, String token) {
        }

        private String email;

        private Device laptop() throws Exception {
                email = "conflict-%s@example.com".formatted(UUID.randomUUID());
                UUID device = UUID.randomUUID();
                MvcResult r = mvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                                {"email":"%s","password":"correct horse","device_id":"%s","device_name":"Laptop","platform":"web"}
                                                """
                                                .formatted(email, device)))
                                .andReturn();
                JsonNode body = json.readTree(r.getResponse().getContentAsString());
                return new Device(UUID.fromString(body.at("/user/id").asText()), device,
                                body.get("access_token").asText());
        }

        private Device another(Device first, String name) throws Exception {
                UUID device = UUID.randomUUID();
                MvcResult r = mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                                {"email":"%s","password":"correct horse","device_id":"%s","device_name":"%s","platform":"web"}
                                                """
                                                .formatted(email, device, name)))
                                .andReturn();
                return new Device(first.userId(), device,
                                json.readTree(r.getResponse().getContentAsString()).get("access_token").asText());
        }

        private ObjectNode row(String type, UUID entityId, String op, ObjectNode payload, String at) {
                ObjectNode row = json.createObjectNode();
                row.put("id", UUID.randomUUID().toString());
                row.put("entity_type", type);
                row.put("entity_id", entityId.toString());
                row.put("op", op);
                row.set("payload", payload);
                row.put("client_at", at);
                return row;
        }

        private ObjectNode noteRow(UUID id, UUID current, boolean pinned, String trashedAt, String at) {
                ObjectNode p = json.createObjectNode();
                p.put("id", id.toString());
                p.put("current_version_id", current.toString());
                p.put("is_pinned", pinned);
                p.put("is_archived", false);
                p.putNull("color");
                if (trashedAt == null) {
                        p.putNull("trashed_at");
                } else {
                        p.put("trashed_at", trashedAt);
                }
                p.put("created_at", "2025-03-01T08:00:00Z");
                p.put("updated_at", at);
                return row("note", id, "update", p, at);
        }

        private ObjectNode versionRow(UUID id, UUID note, UUID parent, Device by, String body, String at) {
                ObjectNode p = json.createObjectNode();
                p.put("id", id.toString());
                p.put("note_id", note.toString());
                if (parent == null) {
                        p.putNull("parent_version_id");
                } else {
                        p.put("parent_version_id", parent.toString());
                }
                p.put("device_id", by.id().toString());
                p.put("kind", "text");
                p.put("title", "Groceries");
                p.put("body", body);
                p.putNull("checklist_items");
                p.put("created_at", at);
                return row("version", id, "create", p, at);
        }

        private ObjectNode pickRow(JsonNode conflict, UUID chosen, String at) {
                ObjectNode p = conflict.deepCopy();
                p.put("chosen_version_id", chosen.toString());
                p.put("resolved_at", at);
                return row("conflict", UUID.fromString(conflict.get("id").asText()), "update", p, at);
        }

        private JsonNode push(Device d, ObjectNode... rows) throws Exception {
                ObjectNode body = json.createObjectNode();
                body.put("device_id", d.id().toString());
                ArrayNode array = body.putArray("rows");
                List.of(rows).forEach(array::add);
                MvcResult r = mvc.perform(post("/sync/push").contentType(MediaType.APPLICATION_JSON)
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + d.token()).content(body.toString()))
                                .andReturn();
                assertThat(r.getResponse().getStatus()).isEqualTo(200);
                return json.readTree(r.getResponse().getContentAsString());
        }

        private JsonNode pull(Device d, long since) throws Exception {
                MvcResult r = mvc.perform(get("/sync/pull").param("device_id", d.id().toString())
                                .param("since", String.valueOf(since))
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + d.token()))
                                .andReturn();
                assertThat(r.getResponse().getStatus()).isEqualTo(200);
                return json.readTree(r.getResponse().getContentAsString());
        }

        private UUID current(UUID note) {
                return jdbc.queryForObject("SELECT current_version_id FROM notes WHERE id = ?", UUID.class, note);
        }

        private int conflictsOn(UUID note) {
                return jdbc.queryForObject("SELECT count(*) FROM conflicts WHERE note_id = ?", Integer.class, note);
        }

        /** Laptop writes note N with v1, online. Both devices then go offline. */
        private UUID noteWithFirstVersion(Device laptop, UUID v1) throws Exception {
                UUID note = UUID.randomUUID();
                JsonNode res = push(laptop, versionRow(v1, note, null, laptop, "Milk\nEggs", "2025-03-01T08:00:00Z"),
                                noteRow(note, v1, false, null, "2025-03-01T08:00:00Z"));
                assertThat(res.get("rejected")).isEmpty();
                return note;
        }

        @Test
        void theEditThatArrivesFirstMergesAndTheLaterOneIsTheConflict() throws Exception {
                Device laptop = laptop();
                Device phone = another(laptop, "Phone");
                UUID v1 = UUID.randomUUID();
                UUID v2 = UUID.randomUUID();
                UUID v3 = UUID.randomUUID();
                UUID note = noteWithFirstVersion(laptop, v1);

                // The phone's edit was made first by its clock, but reaches the server second.
                JsonNode first = push(laptop,
                                versionRow(v2, note, v1, laptop, "Milk\nEggs\nBread", "2025-03-03T10:05:00Z"));
                assertThat(first.get("conflicts")).isEmpty();
                assertThat(current(note)).isEqualTo(v2);

                long before = pull(laptop, 0).get("bookmark").asLong();
                JsonNode second = push(phone,
                                versionRow(v3, note, v1, phone, "Milk\nEggs\nTea", "2025-03-03T10:00:00Z"),
                                noteRow(note, v3, false, null, "2025-03-03T10:00:00Z"));

                assertThat(second.get("rejected")).isEmpty();
                assertThat(second.get("conflicts")).hasSize(1);
                JsonNode c = second.at("/conflicts/0");
                assertThat(c.get("note_id").asText()).isEqualTo(note.toString());
                assertThat(c.get("merged_version_id").asText()).isEqualTo(v2.toString());
                assertThat(c.get("conflicting_version_id").asText()).isEqualTo(v3.toString());
                assertThat(c.get("resolved_at").isNull()).isTrue();
                assertThat(c.get("chosen_version_id").isNull()).isTrue();
                // The merged edit stays current. Both texts are kept.
                assertThat(current(note)).isEqualTo(v2);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM note_versions WHERE note_id = ?", Integer.class,
                                note))
                                .isEqualTo(3);

                // Every device pulls the phone's rows, then the conflict. The note row says
                // what the server kept.
                JsonNode changes = pull(laptop, before).get("changes");
                assertThat(changes).hasSize(3);
                assertThat(changes.get(0).get("entity_type").asText()).isEqualTo("version");
                assertThat(changes.get(1).get("entity_type").asText()).isEqualTo("note");
                assertThat(changes.get(1).at("/payload/current_version_id").asText()).isEqualTo(v2.toString());
                assertThat(changes.get(2).get("entity_type").asText()).isEqualTo("conflict");
                assertThat(changes.get(2).get("op").asText()).isEqualTo("create");
                assertThat(changes.get(2).get("device_id").asText()).isEqualTo(phone.id().toString());
                assertThat(changes.get(2).get("payload")).isEqualTo(c);
        }

        @Test
        void anEditOnTheCurrentVersionIsNotAConflict() throws Exception {
                Device laptop = laptop();
                Device phone = another(laptop, "Phone");
                UUID v1 = UUID.randomUUID();
                UUID v2 = UUID.randomUUID();
                UUID v3 = UUID.randomUUID();
                UUID note = noteWithFirstVersion(laptop, v1);

                assertThat(push(laptop, versionRow(v2, note, v1, laptop, "a", "2025-03-03T10:00:00Z")).get("conflicts"))
                                .isEmpty();
                // The phone pulled v2 before editing.
                assertThat(push(phone, versionRow(v3, note, v2, phone, "b", "2025-03-03T10:05:00Z")).get("conflicts"))
                                .isEmpty();
                assertThat(current(note)).isEqualTo(v3);
                assertThat(conflictsOn(note)).isZero();
        }

        @Test
        void threeDevicesOnTheSameParentMakeTwoConflictsAgainstTheFirstArrival() throws Exception {
                Device laptop = laptop();
                Device phone = another(laptop, "Phone");
                Device tablet = another(laptop, "Tablet");
                UUID v1 = UUID.randomUUID();
                UUID v2 = UUID.randomUUID();
                UUID v3 = UUID.randomUUID();
                UUID v4 = UUID.randomUUID();
                UUID note = noteWithFirstVersion(laptop, v1);

                push(phone, versionRow(v3, note, v1, phone, "phone", "2025-03-03T10:00:00Z"));
                push(tablet, versionRow(v4, note, v1, tablet, "tablet", "2025-03-03T09:00:00Z"));
                push(laptop, versionRow(v2, note, v1, laptop, "laptop", "2025-03-03T08:00:00Z"));

                // The phone arrived first, so it merged. The tablet and the laptop are the
                // conflicts.
                assertThat(current(note)).isEqualTo(v3);
                assertThat(jdbc.queryForList(
                                "SELECT conflicting_version_id FROM conflicts WHERE note_id = ? AND merged_version_id = ?",
                                UUID.class, note, v3)).containsExactlyInAnyOrder(v4, v2);
        }

        @Test
        void pinLabelsAndTicksNeverConflict() throws Exception {
                Device laptop = laptop();
                Device phone = another(laptop, "Phone");
                UUID v1 = UUID.randomUUID();
                UUID note = noteWithFirstVersion(laptop, v1);
                UUID label = UUID.randomUUID();
                ObjectNode labelPayload = json.createObjectNode().put("id", label.toString()).put("name", "Home")
                                .put("updated_at", "2025-03-03T09:00:00Z");
                push(laptop, row("label", label, "create", labelPayload, "2025-03-03T09:00:00Z"));

                ObjectNode link = json.createObjectNode().put("note_id", note.toString())
                                .put("label_id", label.toString())
                                .put("is_removed", false).put("updated_at", "2025-03-03T10:00:00Z");
                ObjectNode tick = json.createObjectNode().put("note_id", note.toString())
                                .put("item_id", UUID.randomUUID().toString()).put("ticked", true)
                                .put("updated_at", "2025-03-03T10:00:00Z");
                JsonNode a = push(laptop, noteRow(note, v1, true, null, "2025-03-03T10:00:00Z"),
                                row("note_label", note, "update", link, "2025-03-03T10:00:00Z"),
                                row("tick", note, "update", tick, "2025-03-03T10:00:00Z"));
                JsonNode b = push(phone, noteRow(note, v1, false, null, "2025-03-03T09:00:00Z"),
                                row("note_label", note, "update", link.deepCopy().put("is_removed", true),
                                                "2025-03-03T09:00:00Z"),
                                row("tick", note, "update", tick.deepCopy().put("ticked", false),
                                                "2025-03-03T09:00:00Z"));

                assertThat(a.get("conflicts")).isEmpty();
                assertThat(b.get("conflicts")).isEmpty();
                assertThat(conflictsOn(note)).isZero();
                // The later push wins each one.
                assertThat(jdbc.queryForObject("SELECT is_pinned FROM notes WHERE id = ?", Boolean.class, note))
                                .isFalse();
                assertThat(jdbc.queryForObject("SELECT is_removed FROM note_labels WHERE note_id = ?", Boolean.class,
                                note))
                                .isTrue();
                assertThat(jdbc.queryForObject("SELECT ticked FROM checklist_ticks WHERE note_id = ?", Boolean.class,
                                note))
                                .isFalse();
                assertThat(current(note)).isEqualTo(v1);
        }

        @Test
        void moreEditsOnTheBadgedSideMoveTheBadgeInsteadOfAddingConflicts() throws Exception {
                Device laptop = laptop();
                Device phone = another(laptop, "Phone");
                UUID v1 = UUID.randomUUID();
                UUID v2 = UUID.randomUUID();
                UUID v3 = UUID.randomUUID();
                UUID v5 = UUID.randomUUID();
                UUID v6 = UUID.randomUUID();
                UUID note = noteWithFirstVersion(laptop, v1);
                push(laptop, versionRow(v2, note, v1, laptop, "laptop", "2025-03-03T10:00:00Z"));

                // Two edits in one push: one conflict, badged on the newest.
                JsonNode res = push(phone, versionRow(v3, note, v1, phone, "phone 1", "2025-03-03T10:01:00Z"),
                                versionRow(v5, note, v3, phone, "phone 2", "2025-03-03T10:02:00Z"));
                assertThat(res.get("conflicts")).hasSize(1);
                assertThat(res.at("/conflicts/0/conflicting_version_id").asText()).isEqualTo(v5.toString());

                // One more edit in a later push moves the badge again, as an update.
                long before = pull(laptop, 0).get("bookmark").asLong();
                JsonNode later = push(phone, versionRow(v6, note, v5, phone, "phone 3", "2025-03-03T10:03:00Z"));
                assertThat(later.at("/conflicts/0/conflicting_version_id").asText()).isEqualTo(v6.toString());
                assertThat(conflictsOn(note)).isEqualTo(1);
                JsonNode changes = pull(laptop, before).get("changes");
                assertThat(changes.get(1).get("entity_type").asText()).isEqualTo("conflict");
                assertThat(changes.get(1).get("op").asText()).isEqualTo("update");
                assertThat(current(note)).isEqualTo(v2);
        }

        @Test
        void theLaterPickWinsAndNothingIsDiscarded() throws Exception {
                Device laptop = laptop();
                Device phone = another(laptop, "Phone");
                UUID v1 = UUID.randomUUID();
                UUID v2 = UUID.randomUUID();
                UUID v3 = UUID.randomUUID();
                UUID note = noteWithFirstVersion(laptop, v1);
                push(laptop, versionRow(v2, note, v1, laptop, "laptop", "2025-03-03T10:00:00Z"));
                JsonNode conflict = push(phone, versionRow(v3, note, v1, phone, "phone", "2025-03-03T10:05:00Z"))
                                .at("/conflicts/0");

                // The phone's clock says its pick came first, but it reaches the server second.
                JsonNode a = push(laptop, pickRow(conflict, v3, "2025-03-03T12:00:00Z"));
                assertThat(a.get("rejected")).isEmpty();
                assertThat(current(note)).isEqualTo(v3);
                JsonNode b = push(phone, pickRow(conflict, v2, "2025-03-03T11:00:00Z"));
                assertThat(b.get("rejected")).isEmpty();

                assertThat(current(note)).isEqualTo(v2);
                assertThat(jdbc.queryForObject("SELECT chosen_version_id FROM conflicts WHERE note_id = ?", UUID.class,
                                note))
                                .isEqualTo(v2);
                assertThat(jdbc.queryForObject(
                                "SELECT count(*) FROM conflicts WHERE note_id = ? AND resolved_at IS NOT NULL",
                                Integer.class, note)).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM note_versions WHERE note_id = ?", Integer.class,
                                note))
                                .isEqualTo(3);
        }

        @Test
        void aPickOfAnUnknownConflictOrAnotherNotesVersionIsRejected() throws Exception {
                Device laptop = laptop();
                Device phone = another(laptop, "Phone");
                UUID v1 = UUID.randomUUID();
                UUID v2 = UUID.randomUUID();
                UUID v3 = UUID.randomUUID();
                UUID note = noteWithFirstVersion(laptop, v1);
                UUID other = noteWithFirstVersion(laptop, UUID.randomUUID());
                push(laptop, versionRow(v2, note, v1, laptop, "laptop", "2025-03-03T10:00:00Z"));
                JsonNode conflict = push(phone, versionRow(v3, note, v1, phone, "phone", "2025-03-03T10:05:00Z"))
                                .at("/conflicts/0");

                ObjectNode unknown = conflict.deepCopy();
                unknown.put("id", UUID.randomUUID().toString());
                UUID otherVersion = current(other);
                JsonNode res = push(laptop, pickRow(unknown, v3, "2025-03-03T12:00:00Z"),
                                pickRow(conflict, otherVersion, "2025-03-03T12:00:00Z"));
                assertThat(res.get("accepted")).isEmpty();
                assertThat(res.at("/rejected/0/message").asText()).isEqualTo("The conflict was not found.");
                assertThat(res.at("/rejected/1/message").asText())
                                .isEqualTo("conflict.chosen_version_id was not found");
                assertThat(current(note)).isEqualTo(v2);
        }

        @Test
        void anEditAfterATrashElsewhereStaysInTheTrashWithTheNewVersion() throws Exception {
                Device laptop = laptop();
                Device phone = another(laptop, "Phone");
                UUID v1 = UUID.randomUUID();
                UUID v2 = UUID.randomUUID();
                UUID note = noteWithFirstVersion(laptop, v1);

                push(laptop, noteRow(note, v1, false, "2025-03-03T10:00:00Z", "2025-03-03T10:00:00Z"));
                JsonNode res = push(phone, versionRow(v2, note, v1, phone, "edited offline", "2025-03-03T10:05:00Z"));

                assertThat(res.get("conflicts")).isEmpty();
                assertThat(current(note)).isEqualTo(v2);
                assertThat(jdbc.queryForObject("SELECT trashed_at IS NOT NULL FROM notes WHERE id = ?", Boolean.class,
                                note))
                                .isTrue();
                assertThat(conflictsOn(note)).isZero();
        }
}
