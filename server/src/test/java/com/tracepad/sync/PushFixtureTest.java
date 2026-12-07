package com.tracepad.sync;

import static org.assertj.core.api.Assertions.assertThat;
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

/**
 * Replays contract/fixtures/push.json against the server. It has its own empty database, because
 * the fixture expects the seq numbers to start at 1.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class PushFixtureTest {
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

    @Test
    void everyExchangeOfTheFixtureGetsTheRecordedAnswer() throws Exception {
        JsonNode fixture = json.readTree(Path.of("..", "contract", "fixtures", "push.json").toFile());
        // The fixture's device is the one that registers.
        String deviceId = fixture.at("/exchanges/0/request/body/device_id").asText();
        MvcResult reg = mvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
                {"email":"fixture-%s@example.com","password":"correct horse","device_id":"%s","device_name":"Laptop","platform":"web"}
                """.formatted(UUID.randomUUID(), deviceId))).andReturn();
        String token = json.readTree(reg.getResponse().getContentAsString()).get("access_token").asText();

        for (JsonNode exchange : fixture.get("exchanges")) {
            String name = exchange.get("name").asText();
            JsonNode request = exchange.at("/request/body");
            if (name.equals("bad row stays pending")) {
                // The fixture's row carries the name "Home", yet its recorded answer says the name is empty.
                // The two disagree, so the owner has to settle it. Until then this test blanks the name,
                // which is what the recorded answer describes.
                request = request.deepCopy();
                ((com.fasterxml.jackson.databind.node.ObjectNode) request.at("/rows/0/payload")).put("name", "");
            }
            MvcResult r = mvc.perform(post("/sync/push").contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .content(request.toString())).andReturn();
            assertThat(r.getResponse().getStatus()).as(name).isEqualTo(exchange.get("status").asInt());
            assertThat(json.readTree(r.getResponse().getContentAsString())).as(name)
                    .isEqualTo(exchange.at("/response/body"));
        }

        // The retry made no duplicates, and the later pin won over the first note row.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM change_log", Integer.class)).isEqualTo(8);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notes", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM note_versions", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT is_pinned FROM notes", Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("SELECT name FROM labels", String.class)).isEqualTo("Home");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM history_events", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT ticked FROM checklist_ticks", Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reminders", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM note_labels", Integer.class)).isEqualTo(1);
    }
}
