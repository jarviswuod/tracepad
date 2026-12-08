package com.tracepad.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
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
 * Draft sync (flow section 8): one draft per note and device, never replaced or
 * removed by another device, and pulled with the name of the device that typed it.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class DraftSyncApiTest {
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

    private record Device(UUID userId, UUID deviceId, String token) {
    }

    private Device laptop() throws Exception {
        UUID device = UUID.randomUUID();
        MvcResult r = mvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
                {"email":"draft-%s@example.com","password":"correct horse","device_id":"%s","device_name":"Laptop","platform":"web"}
                """.formatted(UUID.randomUUID(), device))).andReturn();
        JsonNode body = json.readTree(r.getResponse().getContentAsString());
        return new Device(UUID.fromString(body.at("/user/id").asText()), device, body.get("access_token").asText());
    }

    private Device phone(Device laptop) throws Exception {
        UUID device = UUID.randomUUID();
        String email = jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, laptop.userId());
        MvcResult r = mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
                {"email":"%s","password":"correct horse","device_id":"%s","device_name":"Phone","platform":"android"}
                """.formatted(email, device))).andReturn();
        return new Device(laptop.userId(), device,
                json.readTree(r.getResponse().getContentAsString()).get("access_token").asText());
    }

    private ObjectNode row(String type, UUID entityId, String op, ObjectNode payload) {
        ObjectNode row = json.createObjectNode();
        row.put("id", UUID.randomUUID().toString());
        row.put("entity_type", type);
        row.put("entity_id", entityId.toString());
        row.put("op", op);
        row.set("payload", payload);
        row.put("client_at", "2025-03-01T08:00:00Z");
        return row;
    }

    /** A note and its first version, pushed by {@code by}. Returns the version id. */
    private UUID note(Device by, UUID noteId) throws Exception {
        UUID versionId = UUID.randomUUID();
        ObjectNode v = json.createObjectNode();
        v.put("id", versionId.toString());
        v.put("note_id", noteId.toString());
        v.putNull("parent_version_id");
        v.put("device_id", by.deviceId().toString());
        v.put("kind", "text");
        v.put("title", "Groceries");
        v.put("body", "Milk");
        v.putNull("checklist_items");
        v.put("created_at", "2025-03-01T08:00:00Z");
        ObjectNode n = json.createObjectNode();
        n.put("id", noteId.toString());
        n.put("current_version_id", versionId.toString());
        n.put("is_pinned", false);
        n.put("is_archived", false);
        n.putNull("color");
        n.putNull("trashed_at");
        n.put("created_at", "2025-03-01T08:00:00Z");
        n.put("updated_at", "2025-03-01T08:00:00Z");
        JsonNode result = ok(push(by, row("version", versionId, "create", v), row("note", noteId, "create", n)));
        assertThat(result.get("rejected")).isEmpty();
        return versionId;
    }

    private ObjectNode draftPayload(UUID noteId, UUID deviceId, UUID base, String body, String at) {
        ObjectNode p = json.createObjectNode();
        p.put("note_id", noteId.toString());
        p.put("device_id", deviceId.toString());
        if (base == null) {
            p.putNull("base_version_id");
        } else {
            p.put("base_version_id", base.toString());
        }
        p.put("kind", "text");
        p.put("title", "Groceries");
        p.put("body", body);
        p.putNull("checklist_items");
        p.put("updated_at", at);
        return p;
    }

    private ObjectNode draftRow(Device by, UUID noteId, UUID base, String body, String at) {
        return row("draft", noteId, "update", draftPayload(noteId, by.deviceId(), base, body, at));
    }

    private ObjectNode draftDelete(UUID noteId) {
        return row("draft", noteId, "delete", json.createObjectNode());
    }

    private MvcResult push(Device by, ObjectNode... rows) throws Exception {
        ObjectNode body = json.createObjectNode();
        body.put("device_id", by.deviceId().toString());
        ArrayNode array = body.putArray("rows");
        for (ObjectNode r : rows) {
            array.add(r);
        }
        return mvc.perform(post("/sync/push").contentType(MediaType.APPLICATION_JSON).content(body.toString())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + by.token())).andReturn();
    }

    private JsonNode ok(MvcResult r) throws Exception {
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        return json.readTree(r.getResponse().getContentAsString());
    }

    private List<String> draftBodies(UUID noteId) {
        return jdbc.queryForList("SELECT body FROM drafts WHERE note_id = ? ORDER BY body", String.class, noteId);
    }

    private String draftBody(UUID noteId, UUID deviceId) {
        List<String> found = jdbc.queryForList("SELECT body FROM drafts WHERE note_id = ? AND device_id = ?",
                String.class, noteId, deviceId);
        return found.isEmpty() ? null : found.get(0);
    }

    private List<JsonNode> pulledDrafts(Device by) throws Exception {
        JsonNode page = ok(mvc.perform(get("/sync/pull?device_id=" + by.deviceId() + "&since=0")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + by.token())).andReturn());
        List<JsonNode> drafts = new ArrayList<>();
        page.get("changes").forEach(c -> {
            if (c.get("entity_type").asText().equals("draft")) {
                drafts.add(c);
            }
        });
        return drafts;
    }

    @Test
    void draftsFromTwoDevicesForOneNoteBothSurvive() throws Exception {
        Device laptop = laptop();
        Device phone = phone(laptop);
        UUID noteId = UUID.randomUUID();
        UUID base = note(laptop, noteId);

        assertThat(ok(push(laptop, draftRow(laptop, noteId, base, "Milk, laptop", "2025-03-01T08:01:00Z")))
                .get("rejected")).isEmpty();
        assertThat(ok(push(phone, draftRow(phone, noteId, base, "Milk, phone", "2025-03-01T08:01:05Z")))
                .get("rejected")).isEmpty();
        // The laptop types on. Its draft changes; the phone's stays.
        ok(push(laptop, draftRow(laptop, noteId, base, "Milk, laptop again", "2025-03-01T08:01:10Z")));

        assertThat(draftBody(noteId, laptop.deviceId())).isEqualTo("Milk, laptop again");
        assertThat(draftBody(noteId, phone.deviceId())).isEqualTo("Milk, phone");
    }

    @Test
    void deletingOneDraftLeavesTheOther() throws Exception {
        Device laptop = laptop();
        Device phone = phone(laptop);
        UUID noteId = UUID.randomUUID();
        UUID base = note(laptop, noteId);
        ok(push(laptop, draftRow(laptop, noteId, base, "Milk, laptop", "2025-03-01T08:01:00Z")));
        ok(push(phone, draftRow(phone, noteId, base, "Milk, phone", "2025-03-01T08:01:05Z")));

        JsonNode result = ok(push(laptop, draftDelete(noteId)));

        assertThat(result.get("rejected")).isEmpty();
        assertThat(draftBodies(noteId)).containsExactly("Milk, phone");
    }

    @Test
    void aDeviceCannotWriteAnotherDevicesDraft() throws Exception {
        Device laptop = laptop();
        Device phone = phone(laptop);
        UUID noteId = UUID.randomUUID();
        UUID base = note(laptop, noteId);
        ok(push(phone, draftRow(phone, noteId, base, "Milk, phone", "2025-03-01T08:01:00Z")));

        // The laptop sends a draft that names the phone as its device.
        JsonNode result = ok(push(laptop,
                row("draft", noteId, "update",
                        draftPayload(noteId, phone.deviceId(), base, "Overwritten", "2025-03-01T08:02:00Z"))));

        assertThat(result.get("rejected")).hasSize(1);
        assertThat(result.at("/rejected/0/code").asText()).isEqualTo("validation_failed");
        assertThat(draftBodies(noteId)).containsExactly("Milk, phone");
    }

    @Test
    void anOlderCopyOfADraftDoesNotReplaceTheNewerOne() throws Exception {
        Device laptop = laptop();
        UUID noteId = UUID.randomUUID();
        UUID base = note(laptop, noteId);
        ok(push(laptop, draftRow(laptop, noteId, base, "newer", "2025-03-01T08:02:00Z")));

        JsonNode result = ok(push(laptop, draftRow(laptop, noteId, base, "older", "2025-03-01T08:01:00Z")));

        assertThat(result.get("accepted")).hasSize(1);
        assertThat(draftBody(noteId, laptop.deviceId())).isEqualTo("newer");
    }

    @Test
    void aDraftNeedsANoteOfThisAccountAndABaseVersionOfThatNote() throws Exception {
        Device laptop = laptop();
        Device stranger = laptop();
        UUID noteId = UUID.randomUUID();
        UUID base = note(laptop, noteId);
        UUID otherNote = UUID.randomUUID();
        UUID otherBase = note(laptop, otherNote);

        JsonNode unknown = ok(push(laptop, draftRow(laptop, UUID.randomUUID(), null, "x", "2025-03-01T08:01:00Z")));
        JsonNode foreign = ok(push(stranger, draftRow(stranger, noteId, base, "x", "2025-03-01T08:01:00Z")));
        JsonNode wrongBase = ok(push(laptop, draftRow(laptop, noteId, otherBase, "x", "2025-03-01T08:01:00Z")));

        assertThat(unknown.get("rejected")).hasSize(1);
        assertThat(foreign.get("rejected")).hasSize(1);
        assertThat(wrongBase.get("rejected")).hasSize(1);
        assertThat(draftBodies(noteId)).isEmpty();
    }

    @Test
    void deletingADraftThatIsGoneIsAccepted() throws Exception {
        Device laptop = laptop();
        UUID noteId = UUID.randomUUID();
        note(laptop, noteId);

        JsonNode gone = ok(push(laptop, draftDelete(noteId)));
        JsonNode noNote = ok(push(laptop, draftDelete(UUID.randomUUID())));

        assertThat(gone.get("accepted")).hasSize(1);
        assertThat(noNote.get("accepted")).hasSize(1);
    }

    @Test
    void aVersionAndTheDraftDeleteInOnePushLeaveNoDraft() throws Exception {
        Device laptop = laptop();
        UUID noteId = UUID.randomUUID();
        UUID base = note(laptop, noteId);
        ok(push(laptop, draftRow(laptop, noteId, base, "Milk, Eggs", "2025-03-01T08:01:00Z")));

        // Leaving the note: the draft becomes a version, and the draft is deleted.
        UUID next = UUID.randomUUID();
        ObjectNode v = json.createObjectNode();
        v.put("id", next.toString());
        v.put("note_id", noteId.toString());
        v.put("parent_version_id", base.toString());
        v.put("device_id", laptop.deviceId().toString());
        v.put("kind", "text");
        v.put("title", "Groceries");
        v.put("body", "Milk, Eggs");
        v.putNull("checklist_items");
        v.put("created_at", "2025-03-01T08:02:00Z");
        JsonNode result = ok(push(laptop, row("version", next, "create", v), draftDelete(noteId)));

        assertThat(result.get("rejected")).isEmpty();
        assertThat(draftBodies(noteId)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT current_version_id FROM notes WHERE id = ?", UUID.class, noteId))
                .isEqualTo(next);
    }

    @Test
    void otherDevicesPullDraftsWithTheTypingDevicesName() throws Exception {
        Device laptop = laptop();
        Device phone = phone(laptop);
        UUID noteId = UUID.randomUUID();
        UUID base = note(laptop, noteId);
        ok(push(laptop, draftRow(laptop, noteId, base, "Milk, laptop", "2025-03-01T08:01:00Z")));
        ok(push(laptop, draftDelete(noteId)));

        List<JsonNode> drafts = pulledDrafts(phone);

        assertThat(drafts).hasSize(2);
        assertThat(drafts.get(0).get("op").asText()).isEqualTo("update");
        assertThat(drafts.get(0).get("device_id").asText()).isEqualTo(laptop.deviceId().toString());
        assertThat(drafts.get(0).get("device_name").asText()).isEqualTo("Laptop");
        assertThat(drafts.get(0).at("/payload/body").asText()).isEqualTo("Milk, laptop");
        assertThat(drafts.get(1).get("op").asText()).isEqualTo("delete");
        assertThat(drafts.get(1).get("device_id").asText()).isEqualTo(laptop.deviceId().toString());
        assertThat(drafts.get(1).get("device_name").asText()).isEqualTo("Laptop");
    }

    @Test
    void deletingTheNoteForeverTakesItsDrafts() throws Exception {
        Device laptop = laptop();
        Device phone = phone(laptop);
        UUID noteId = UUID.randomUUID();
        UUID base = note(laptop, noteId);
        ok(push(phone, draftRow(phone, noteId, base, "Milk, phone", "2025-03-01T08:01:00Z")));

        ok(push(laptop, row("note", noteId, "purge", json.createObjectNode())));

        assertThat(draftBodies(noteId)).isEmpty();
    }
}
