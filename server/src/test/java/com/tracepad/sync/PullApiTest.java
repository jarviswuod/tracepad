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

/** GET /sync/pull: after-bookmark rows, paging, tombstones, "bookmark too old", sync_state and isolation. */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class PullApiTest {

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

    private record Account(UUID userId, UUID deviceId, String token) {
    }

    private Account account() throws Exception {
        UUID device = UUID.randomUUID();
        MvcResult r = mvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
                {"email":"pull-%s@example.com","password":"correct horse","device_id":"%s","device_name":"Laptop","platform":"web"}
                """.formatted(UUID.randomUUID(), device))).andReturn();
        JsonNode body = json.readTree(r.getResponse().getContentAsString());
        return new Account(UUID.fromString(body.at("/user/id").asText()), device, body.get("access_token").asText());
    }

    /** A second device of the same user, made by logging in again. */
    private Account secondDevice(Account a) throws Exception {
        UUID device = UUID.randomUUID();
        String email = jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, a.userId());
        MvcResult r = mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
                {"email":"%s","password":"correct horse","device_id":"%s","device_name":"Phone","platform":"android"}
                """.formatted(email, device))).andReturn();
        return new Account(a.userId(), device, json.readTree(r.getResponse().getContentAsString()).get("access_token").asText());
    }

    /** Pushes one label per name and returns the seqs the server gave them. */
    private List<Long> pushLabels(Account a, String... names) throws Exception {
        List<Long> seqs = new ArrayList<>();
        for (String name : names) {
            UUID id = UUID.randomUUID();
            seqs.add(push(a, UUID.randomUUID(), "label", id, "create",
                    "{\"id\":\"%s\",\"name\":\"%s\",\"updated_at\":\"2025-03-01T08:00:00Z\"}".formatted(id, name)));
        }
        return seqs;
    }

    private long push(Account a, UUID rowId, String type, UUID entityId, String op, String payload) throws Exception {
        MvcResult r = mvc.perform(post("/sync/push").contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + a.token())
                .content("""
                        {"device_id":"%s","rows":[{"id":"%s","entity_type":"%s","entity_id":"%s","op":"%s","payload":%s,"client_at":"2025-03-01T08:00:00Z"}]}
                        """.formatted(a.deviceId(), rowId, type, entityId, op, payload))).andReturn();
        JsonNode body = json.readTree(r.getResponse().getContentAsString());
        assertThat(body.get("accepted")).as("row accepted").hasSize(1);
        return body.at("/accepted/0/seq").asLong();
    }

    private MvcResult pull(Account a, UUID deviceId, String query) throws Exception {
        return mvc.perform(get("/sync/pull?device_id=" + deviceId + query)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + a.token())).andReturn();
    }

    private JsonNode pullOk(Account a, long since, Integer limit) throws Exception {
        MvcResult r = pull(a, a.deviceId(), "&since=" + since + (limit == null ? "" : "&limit=" + limit));
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        return json.readTree(r.getResponse().getContentAsString());
    }

    private static List<Long> seqsOf(JsonNode body) {
        List<Long> seqs = new ArrayList<>();
        body.get("changes").forEach(c -> seqs.add(c.get("seq").asLong()));
        return seqs;
    }

    @Test
    void pullAfterZeroReturnsEveryRowOldestFirstWithItsFields() throws Exception {
        Account a = account();
        List<Long> seqs = pushLabels(a, "One", "Two", "Three");
        JsonNode body = pullOk(a, 0, null);
        assertThat(seqsOf(body)).isEqualTo(seqs);
        assertThat(body.get("has_more").asBoolean()).isFalse();
        assertThat(body.get("bookmark").asLong()).isEqualTo(seqs.get(2));
        JsonNode first = body.at("/changes/0");
        assertThat(first.get("device_id").asText()).isEqualTo(a.deviceId().toString());
        assertThat(first.get("entity_type").asText()).isEqualTo("label");
        assertThat(first.get("op").asText()).isEqualTo("create");
        assertThat(first.at("/payload/name").asText()).isEqualTo("One");
        assertThat(first.get("client_at").asText()).isEqualTo("2025-03-01T08:00:00Z");
        assertThat(first.get("received_at").asText()).endsWith("Z");
        assertThat(first.has("row_id")).isTrue();
    }

    @Test
    void pullAfterABookmarkReturnsOnlyNewerRows() throws Exception {
        Account a = account();
        List<Long> seqs = pushLabels(a, "One", "Two", "Three");
        JsonNode body = pullOk(a, seqs.get(0), null);
        assertThat(seqsOf(body)).isEqualTo(seqs.subList(1, 3));
        JsonNode none = pullOk(a, seqs.get(2), null);
        assertThat(none.get("changes")).isEmpty();
        assertThat(none.get("bookmark").asLong()).isEqualTo(seqs.get(2));
        assertThat(none.get("has_more").asBoolean()).isFalse();
    }

    @Test
    void rowsComeInPagesAndTheBookmarkWalksForward() throws Exception {
        Account a = account();
        List<Long> seqs = pushLabels(a, "A", "B", "C", "D", "E");
        JsonNode page1 = pullOk(a, 0, 2);
        assertThat(seqsOf(page1)).isEqualTo(seqs.subList(0, 2));
        assertThat(page1.get("has_more").asBoolean()).isTrue();
        assertThat(page1.get("bookmark").asLong()).isEqualTo(seqs.get(1));
        JsonNode page2 = pullOk(a, page1.get("bookmark").asLong(), 2);
        assertThat(seqsOf(page2)).isEqualTo(seqs.subList(2, 4));
        assertThat(page2.get("has_more").asBoolean()).isTrue();
        JsonNode page3 = pullOk(a, page2.get("bookmark").asLong(), 2);
        assertThat(seqsOf(page3)).isEqualTo(seqs.subList(4, 5));
        assertThat(page3.get("has_more").asBoolean()).isFalse();
        // A page that ends exactly on the last row has no more.
        assertThat(pullOk(a, seqs.get(2), 2).get("has_more").asBoolean()).isFalse();
    }

    @Test
    void aNoteDeletedForeverComesBackAsAPurgeRowAndKeepsItsTombstone() throws Exception {
        Account a = account();
        UUID noteId = UUID.randomUUID();
        long purgeSeq = push(a, UUID.randomUUID(), "note", noteId, "purge", "{}");
        Account phone = secondDevice(a);
        JsonNode body = pullOk(phone, 0, null);
        assertThat(seqsOf(body)).containsExactly(purgeSeq);
        assertThat(body.at("/changes/0/entity_type").asText()).isEqualTo("note");
        assertThat(body.at("/changes/0/entity_id").asText()).isEqualTo(noteId.toString());
        assertThat(body.at("/changes/0/op").asText()).isEqualTo("purge");
        assertThat(body.at("/changes/0/device_id").asText()).isEqualTo(a.deviceId().toString());
        assertThat(jdbc.queryForObject("SELECT seq FROM tombstones WHERE entity_id = ?", Long.class, noteId))
                .isEqualTo(purgeSeq);
    }

    @Test
    void aBookmarkNotPulledForOverSixtyDaysIsTooOld() throws Exception {
        Account a = account();
        List<Long> seqs = pushLabels(a, "One", "Two");
        pullOk(a, 0, null);
        jdbc.update("UPDATE sync_state SET last_pull_at = now() - interval '61 days' WHERE device_id = ?", a.deviceId());
        MvcResult old = pull(a, a.deviceId(), "&since=" + seqs.get(0));
        assertThat(old.getResponse().getStatus()).isEqualTo(410);
        assertThat(old.getResponse().getContentType()).startsWith("application/problem+json");
        JsonNode problem = json.readTree(old.getResponse().getContentAsString());
        assertThat(problem.get("code").asText()).isEqualTo("bookmark_too_old");
        assertThat(problem.get("detail").asText()).isEqualTo("The bookmark is too old. Download everything again.");
        assertThat(problem.get("status").asInt()).isEqualTo(410);
        // The refused pull changes nothing.
        assertThat(jdbc.queryForObject("SELECT last_pulled_seq FROM sync_state WHERE device_id = ?", Long.class,
                a.deviceId())).isEqualTo(seqs.get(1));
        assertThat(jdbc.queryForObject("SELECT last_pull_at < now() - interval '60 days' FROM sync_state WHERE device_id = ?",
                Boolean.class, a.deviceId())).isTrue();
        // The full download works, and afterwards the bookmark is fresh again.
        assertThat(seqsOf(pullOk(a, 0, null))).isEqualTo(seqs);
        assertThat(pull(a, a.deviceId(), "&since=" + seqs.get(0)).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void aBookmarkPulledFiftyNineDaysAgoIsStillGood() throws Exception {
        Account a = account();
        List<Long> seqs = pushLabels(a, "One", "Two");
        pullOk(a, 0, null);
        jdbc.update("UPDATE sync_state SET last_pull_at = now() - interval '59 days' WHERE device_id = ?", a.deviceId());
        assertThat(seqsOf(pullOk(a, seqs.get(0), null))).isEqualTo(seqs.subList(1, 2));
    }

    @Test
    void aDeviceThatNeverPulledCanStartFromAnyBookmark() throws Exception {
        Account a = account();
        List<Long> seqs = pushLabels(a, "One", "Two");
        Account phone = secondDevice(a);
        assertThat(seqsOf(pullOk(phone, seqs.get(0), null))).isEqualTo(seqs.subList(1, 2));
    }

    @Test
    void pullingUpdatesTheDevicesSyncState() throws Exception {
        Account a = account();
        Account phone = secondDevice(a);
        List<Long> seqs = pushLabels(a, "One", "Two", "Three");
        // The laptop pushed, so it has a row already. The phone has none until it pulls.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_state WHERE device_id = ?", Integer.class,
                phone.deviceId())).isZero();
        pullOk(phone, 0, 2);
        assertThat(jdbc.queryForObject("SELECT last_pulled_seq FROM sync_state WHERE device_id = ?", Long.class,
                phone.deviceId())).isEqualTo(seqs.get(1));
        assertThat(jdbc.queryForObject("SELECT last_pull_at IS NOT NULL FROM sync_state WHERE device_id = ?",
                Boolean.class, phone.deviceId())).isTrue();
        assertThat(jdbc.queryForObject("SELECT user_id FROM sync_state WHERE device_id = ?", UUID.class,
                phone.deviceId())).isEqualTo(a.userId());
        pullOk(phone, seqs.get(1), null);
        assertThat(jdbc.queryForObject("SELECT last_pulled_seq FROM sync_state WHERE device_id = ?", Long.class,
                phone.deviceId())).isEqualTo(seqs.get(2));
        // The laptop's push time is kept, and its other device is untouched.
        pullOk(a, 0, null);
        assertThat(jdbc.queryForObject("SELECT last_push_at IS NOT NULL FROM sync_state WHERE device_id = ?",
                Boolean.class, a.deviceId())).isTrue();
        assertThat(jdbc.queryForObject("SELECT last_pulled_seq FROM sync_state WHERE device_id = ?", Long.class,
                phone.deviceId())).isEqualTo(seqs.get(2));
    }

    @Test
    void anotherUsersRowsAreNeverReturned() throws Exception {
        Account a = account();
        Account b = account();
        List<Long> mine = pushLabels(a, "Mine");
        List<Long> theirs = pushLabels(b, "Theirs");
        assertThat(seqsOf(pullOk(a, 0, null))).isEqualTo(mine);
        assertThat(seqsOf(pullOk(b, 0, null))).isEqualTo(theirs);
        // Even a bookmark before both rows hides the other account's.
        assertThat(pullOk(a, mine.get(0) - 1, null).toString()).doesNotContain("Theirs");
    }

    @Test
    void aDeviceOfAnotherAccountIsRefusedAndGetsNoSyncState() throws Exception {
        Account a = account();
        Account b = account();
        MvcResult r = pull(a, b.deviceId(), "&since=0");
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(json.readTree(r.getResponse().getContentAsString()).get("code").asText()).isEqualTo("validation_failed");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_state WHERE device_id = ?", Integer.class,
                b.deviceId())).isZero();
        assertThat(pull(a, UUID.randomUUID(), "&since=0").getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void badParametersAreRefusedWithAProblemDetail() throws Exception {
        Account a = account();
        for (String query : List.of("", "&since=-1", "&since=abc", "&since=0&limit=0", "&since=0&limit=501",
                "&since=0&limit=x")) {
            MvcResult r = pull(a, a.deviceId(), query);
            assertThat(r.getResponse().getStatus()).as(query).isEqualTo(400);
            JsonNode problem = json.readTree(r.getResponse().getContentAsString());
            assertThat(problem.get("code").asText()).as(query).isEqualTo("validation_failed");
        }
        MvcResult noDevice = mvc.perform(get("/sync/pull?since=0").header(HttpHeaders.AUTHORIZATION, "Bearer " + a.token()))
                .andReturn();
        assertThat(noDevice.getResponse().getStatus()).isEqualTo(400);
        assertThat(pull(a, a.deviceId(), "&since=0&limit=500").getResponse().getStatus()).isEqualTo(200);
        assertThat(pull(a, a.deviceId(), "&since=0&limit=1").getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void theDefaultPageIsTwoHundredRows() throws Exception {
        Account a = account();
        for (int i = 0; i < 201; i++) {
            UUID id = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO change_log (row_id, user_id, device_id, entity_type, entity_id, op, payload, client_at)
                    VALUES (?, ?, ?, 'label', ?, 'create', '{}'::jsonb, now())
                    """, UUID.randomUUID(), a.userId(), a.deviceId(), id);
        }
        JsonNode body = pullOk(a, 0, null);
        assertThat(body.get("changes")).hasSize(200);
        assertThat(body.get("has_more").asBoolean()).isTrue();
    }

    @Test
    void aMissingTokenIsRefused() throws Exception {
        Account a = account();
        MvcResult r = mvc.perform(get("/sync/pull?device_id=" + a.deviceId() + "&since=0")).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(401);
        assertThat(json.readTree(r.getResponse().getContentAsString()).get("code").asText()).isEqualTo("unauthorized");
    }

    @Test
    void aDeletedAccountGetsAccountDeleted() throws Exception {
        Account a = account();
        jdbc.update("UPDATE users SET deleted_at = now() WHERE id = ?", a.userId());
        MvcResult r = pull(a, a.deviceId(), "&since=0");
        assertThat(r.getResponse().getStatus()).isEqualTo(401);
        assertThat(json.readTree(r.getResponse().getContentAsString()).get("code").asText()).isEqualTo("account_deleted");
    }
}
