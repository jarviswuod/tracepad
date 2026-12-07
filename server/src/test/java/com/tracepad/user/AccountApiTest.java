package com.tracepad.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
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

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.http.Cookie;

/** Delete account: password asked, row kept with deleted_at, every refresh token revoked. */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class AccountApiTest {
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

    private static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@example.com";
    }

    private MvcResult register(String email, String password) throws Exception {
        return mvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
                {"email":"%s","password":"%s","device_id":"%s","device_name":"Laptop","platform":"web"}
                """.formatted(email, password, UUID.randomUUID()))).andReturn();
    }

    private MvcResult login(String email, String password) throws Exception {
        return mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
                {"email":"%s","password":"%s","device_id":"%s","device_name":"Phone","platform":"web"}
                """.formatted(email, password, UUID.randomUUID()))).andReturn();
    }

    private MvcResult delete(String accessToken, String password) throws Exception {
        var req = post("/account/delete").contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\":\"%s\"}".formatted(password));
        if (accessToken != null)
            req.header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken);
        return mvc.perform(req).andReturn();
    }

    private JsonNode body(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString());
    }

    private static String access(JsonNode body) {
        return body.get("access_token").asText();
    }

    private MvcResult refresh(String token) throws Exception {
        return mvc.perform(post("/auth/refresh").cookie(new Cookie("refresh_token", token))).andReturn();
    }

    @Test
    void deletingSetsDeletedAtKeepsTheRowAndRevokesEverySession() throws Exception {
        String email = uniqueEmail();
        MvcResult laptop = register(email, "correct horse");
        MvcResult phone = login(email, "correct horse");
        UUID id = UUID.fromString(body(laptop).get("user").get("id").asText());
        String hashBefore = jdbc.queryForObject("SELECT password_hash FROM users WHERE id = ?", String.class, id);

        MvcResult r = delete(access(body(laptop)), "correct horse");

        assertThat(r.getResponse().getStatus()).isEqualTo(204);
        assertThat(r.getResponse().getContentAsString()).isEmpty();
        assertThat(r.getResponse().getHeader(HttpHeaders.SET_COOKIE)).contains("refresh_token=;", "Max-Age=0",
                "HttpOnly", "Path=/auth");
        // The row stays, only marked.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE id = ?", Integer.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT deleted_at IS NOT NULL FROM users WHERE id = ?", Boolean.class, id))
                .isTrue();
        assertThat(jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, id)).isEqualTo(email);
        assertThat(jdbc.queryForObject("SELECT password_hash FROM users WHERE id = ?", String.class, id))
                .isEqualTo(hashBefore);
        // Every device's refresh token is revoked, and the rows stay.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE user_id = ?", Integer.class, id))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM refresh_tokens WHERE user_id = ? AND revoked_at IS NULL", Integer.class, id))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM devices WHERE user_id = ?", Integer.class, id))
                .isEqualTo(2);
        // Other devices find out on their next refresh, and nobody can log in.
        assertThat(refresh(phone.getResponse().getCookie("refresh_token").getValue()).getResponse().getStatus())
                .isEqualTo(401);
        assertThat(refresh(laptop.getResponse().getCookie("refresh_token").getValue()).getResponse().getStatus())
                .isEqualTo(401);
        assertThat(login(email, "correct horse").getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void aWrongPasswordIs403AndChangesNothing() throws Exception {
        String email = uniqueEmail();
        MvcResult reg = register(email, "correct horse");
        MvcResult r = delete(access(body(reg)), "not-the-password");
        assertThat(r.getResponse().getStatus()).isEqualTo(403);
        assertThat(r.getResponse().getContentType()).startsWith("application/problem+json");
        assertThat(body(r).get("code").asText()).isEqualTo("wrong_password");
        assertThat(body(r).get("detail").asText()).isEqualTo("The password is wrong.");
        assertThat(jdbc.queryForObject("SELECT deleted_at IS NULL FROM users WHERE email = ?", Boolean.class, email))
                .isTrue();
        assertThat(refresh(reg.getResponse().getCookie("refresh_token").getValue()).getResponse().getStatus())
                .isEqualTo(200);
    }

    @Test
    void aPasswordLongerThanBCryptReadsIsRefused() throws Exception {
        String email = uniqueEmail();
        String password = "p".repeat(72);
        MvcResult reg = register(email, password);
        assertThat(delete(access(body(reg)), password + "extra").getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void aMissingPasswordIs400() throws Exception {
        MvcResult reg = register(uniqueEmail(), "correct horse");
        MvcResult r = delete(access(body(reg)), "");
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(body(r).get("code").asText()).isEqualTo("validation_failed");
    }

    @Test
    void withoutAnAccessTokenTheAnswerIs401() throws Exception {
        MvcResult r = delete(null, "correct horse");
        assertThat(r.getResponse().getStatus()).isEqualTo(401);
        assertThat(body(r).get("code").asText()).isEqualTo("unauthorized");
    }

    @Test
    void deletingTwiceAnswersAccountDeleted() throws Exception {
        MvcResult reg = register(uniqueEmail(), "correct horse");
        assertThat(delete(access(body(reg)), "correct horse").getResponse().getStatus()).isEqualTo(204);
        MvcResult again = delete(access(body(reg)), "correct horse");
        assertThat(again.getResponse().getStatus()).isEqualTo(401);
        assertThat(body(again).get("code").asText()).isEqualTo("account_deleted");
    }

    @Test
    void theEmailCanRegisterAgainAfterTheAccountIsDeleted() throws Exception {
        String email = uniqueEmail();
        MvcResult reg = register(email, "correct horse");
        delete(access(body(reg)), "correct horse");
        assertThat(register(email, "another password").getResponse().getStatus()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ?", Integer.class, email))
                .isEqualTo(2);
    }

    @Test
    void logsNameTheEventAndNothingSecret() throws Exception {
        Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        root.addAppender(logs);
        try {
            String email = uniqueEmail();
            MvcResult reg = register(email, "correct horse");
            delete(access(body(reg)), "not-the-password");
            delete(access(body(reg)), "correct horse");
            delete(access(body(reg)), "correct horse");
            assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage).contains(
                    "account delete rejected: wrong password", "account deleted",
                    "account delete rejected: account gone");
            for (ILoggingEvent e : logs.list) {
                String line = e.getFormattedMessage() + " " + e.getThrowableProxy();
                assertThat(line).doesNotContain(email, "correct horse", "not-the-password", access(body(reg)));
            }
        } finally {
            root.detachAppender(logs);
        }
    }
}
