package com.tracepad.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.file.Path;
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
 * Replays contract/fixtures/conflict.json. The fixture starts after note N and
 * its first version V1
 * exist, so the test writes those first. The values the server makes itself
 * (the conflict id, its
 * row id, and the times) are compared by shape. Seq numbers are compared
 * relative to the first one.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class ConflictFixtureTest {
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

    private String token(String path, String email, String device, String name) throws Exception {
        MvcResult r = mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("""
                {"email":"%s","password":"correct horse","device_id":"%s","device_name":"%s","platform":"web"}
                """.formatted(email, device, name))).andReturn();
        return json.readTree(r.getResponse().getContentAsString()).get("access_token").asText();
    }

    private MvcResult push(String token, JsonNode body) throws Exception {
        return mvc.perform(post("/sync/push").contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token).content(body.toString())).andReturn();
    }

    /**
     * Seq numbers move back by {@code offset}, the gap between the server's seq and
     * the fixture's. Server-made ids and times are replaced by a marker.
     */
    private static void normalize(JsonNode node, long offset) {
        if (node instanceof ObjectNode o) {
            for (String field : new String[] { "seq", "bookmark" }) {
                if (o.has(field) && o.get(field).isNumber()) {
                    o.put(field, o.get(field).asLong() - offset);
                }
            }
            if ("conflict".equals(o.path("entity_type").asText())) {
                o.put("row_id", "server");
                o.put("entity_id", "server");
                o.put("client_at", "server");
                o.put("received_at", "server");
            }
            if (o.has("merged_version_id") && o.has("detected_at")) {
                o.put("id", "server");
                o.put("detected_at", "server");
            }
            if (o.has("received_at") && !o.path("entity_type").asText().equals("conflict")) {
                o.put("received_at", "server");
            }
            o.forEach(child -> normalize(child, offset));
        } else if (node instanceof ArrayNode a) {
            a.forEach(child -> normalize(child, offset));
        }
    }

    @Test
    void theFixtureMergesTheLaptopFlagsThePhoneAndTheLaterPickResolves() throws Exception {
        JsonNode fixture = json.readTree(Path.of("..", "contract", "fixtures", "conflict.json").toFile());
        JsonNode first = fixture.at("/exchanges/0/request/body");
        String laptopId = first.get("device_id").asText();
        String phoneId = fixture.at("/exchanges/1/request/body/device_id").asText();
        String email = "fixture-%s@example.com".formatted(UUID.randomUUID());
        String laptop = token("/auth/register", email, laptopId, "Laptop");
        String phone = token("/auth/login", email, phoneId, "Phone");

        // Before the fixture: note N with V1, written on the laptop and synced.
        JsonNode v2 = first.at("/rows/0/payload");
        JsonNode n = first.at("/rows/1/payload");
        ObjectNode v1 = v2.deepCopy();
        v1.put("id", v2.get("parent_version_id").asText());
        v1.putNull("parent_version_id");
        v1.put("body", "Milk\nEggs");
        v1.put("created_at", "2025-03-01T08:00:00Z");
        ObjectNode note = n.deepCopy();
        note.put("current_version_id", v1.get("id").asText());
        note.put("updated_at", "2025-03-01T08:00:00Z");
        ObjectNode seed = json.createObjectNode().put("device_id", laptopId);
        ArrayNode rows = seed.putArray("rows");
        rows.addObject().put("id", UUID.randomUUID().toString()).put("entity_type", "version")
                .put("entity_id", v1.get("id").asText()).put("op", "create").put("client_at", "2025-03-01T08:00:00Z")
                .set("payload", v1);
        rows.addObject().put("id", UUID.randomUUID().toString()).put("entity_type", "note")
                .put("entity_id", note.get("id").asText()).put("op", "create").put("client_at", "2025-03-01T08:00:00Z")
                .set("payload", note);
        MvcResult seeded = push(laptop, seed);
        long lastSeed = json.readTree(seeded.getResponse().getContentAsString()).at("/accepted/1/seq").asLong();
        long firstExpected = fixture.at("/exchanges/0/response/body/accepted/0/seq").asLong();
        long offset = (lastSeed + 1) - firstExpected;

        String conflictId = null;
        for (JsonNode exchange : fixture.get("exchanges")) {
            String name = exchange.get("name").asText();
            String device = exchange.has("request") && exchange.at("/request/body/device_id").isTextual()
                    ? exchange.at("/request/body/device_id").asText()
                    : exchange.at("/request/query/device_id").asText();
            String token = device.equals(laptopId) ? laptop : phone;
            MvcResult r;
            if (exchange.get("operation").asText().equals("pushSync")) {
                ObjectNode body = exchange.at("/request/body").deepCopy();
                if (conflictId != null) {
                    // The pick names the conflict the server made.
                    for (JsonNode row : body.get("rows")) {
                        if (row.get("entity_type").asText().equals("conflict")) {
                            ((ObjectNode) row).put("entity_id", conflictId);
                            ((ObjectNode) row.get("payload")).put("id", conflictId);
                        }
                    }
                }
                r = push(token, body);
            } else {
                long since = exchange.at("/request/query/since").asLong() + offset;
                r = mvc.perform(get("/sync/pull").param("device_id", exchange.at("/request/query/device_id").asText())
                        .param("since", String.valueOf(since)).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                        .andReturn();
            }
            assertThat(r.getResponse().getStatus()).as(name).isEqualTo(exchange.get("status").asInt());
            JsonNode actual = json.readTree(r.getResponse().getContentAsString());
            if (actual.path("conflicts").size() > 0) {
                conflictId = actual.at("/conflicts/0/id").asText();
            }
            normalize(actual, offset);
            JsonNode expected = exchange.at("/response/body").deepCopy();
            normalize(expected, 0);
            assertThat(actual).as(name).isEqualTo(expected);
        }

        UUID noteId = UUID.fromString(n.get("id").asText());
        String chosen = fixture.at("/exchanges/3/request/body/rows/0/payload/chosen_version_id").asText();
        assertThat(jdbc.queryForObject("SELECT current_version_id FROM notes WHERE id = ?", UUID.class, noteId))
                .hasToString(chosen);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM note_versions WHERE note_id = ?", Integer.class, noteId))
                .isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT chosen_version_id FROM conflicts WHERE note_id = ?", UUID.class,
                noteId)).hasToString(chosen);
    }
}
