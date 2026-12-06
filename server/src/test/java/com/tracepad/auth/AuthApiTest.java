package com.tracepad.auth;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCrypt;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import jakarta.servlet.http.Cookie;

/** Register, login, refresh and logout against a real Postgres. */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class AuthApiTest {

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
    @Autowired
    JwtDecoder jwtDecoder;
    private final ObjectMapper json = new ObjectMapper();

    private static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@example.com";
    }

    private String body(String email, String password, UUID deviceId, String deviceName) {
        return """
                {"email":"%s","password":"%s","device_id":"%s","device_name":"%s","platform":"web"}
                """.formatted(email, password, deviceId, deviceName);
    }

    private MockHttpServletRequestBuilder json(String path, String content) {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(content);
    }

    private MvcResult register(String email, String password, UUID deviceId) throws Exception {
        return mvc.perform(json("/auth/register", body(email, password, deviceId, "Laptop"))).andReturn();
    }

    private MvcResult login(String email, String password, UUID deviceId) throws Exception {
        return mvc.perform(json("/auth/login", body(email, password, deviceId, "Laptop"))).andReturn();
    }

    private static String refreshCookie(MvcResult r) {
        Cookie c = r.getResponse().getCookie("refresh_token");
        assertThat(c).isNotNull();
        return c.getValue();
    }

    private JsonNode bodyOf(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString());
    }

    private MvcResult refresh(String token) throws Exception {
        return mvc.perform(post("/auth/refresh").cookie(new Cookie("refresh_token", token))).andReturn();
    }

    // ---- register ----

    @Test
    void registerCreatesAccountDeviceAndSession() throws Exception {
        String email = uniqueEmail();
        UUID device = UUID.randomUUID();
        MvcResult r = register(email, "correct horse", device);

        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        JsonNode body = bodyOf(r);
        assertThat(body.get("user").get("email").asText()).isEqualTo(email);
        assertThat(body.get("expires_in").asLong()).isEqualTo(900);

        // The password is stored as a BCrypt hash, never as text.
        String hash = jdbc.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, email);
        assertThat(hash).startsWith("$2").isNotEqualTo("correct horse");
        assertThat(BCrypt.checkpw("correct horse", hash)).isTrue();

        // The device exists and belongs to the new user.
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM devices WHERE id = ? AND user_id = ? AND name = 'Laptop' AND platform = 'web'",
                Integer.class, device, UUID.fromString(body.get("user").get("id").asText()))).isEqualTo(1);
    }

    @Test
    void accessTokenLastsAboutFifteenMinutes() throws Exception {
        MvcResult r = register(uniqueEmail(), "correct horse", UUID.randomUUID());
        Jwt jwt = jwtDecoder.decode(bodyOf(r).get("access_token").asText());
        assertThat(jwt.getSubject()).isEqualTo(bodyOf(r).get("user").get("id").asText());
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt())).isEqualTo(Duration.ofMinutes(15));
    }

    @Test
    void refreshCookieIsHttpOnlyStrictAndStoredOnlyAsAHash() throws Exception {
        MvcResult r = register(uniqueEmail(), "correct horse", UUID.randomUUID());
        String header = r.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(header).contains("HttpOnly", "Secure", "SameSite=Strict", "Path=/auth", "Max-Age=2592000");

        String token = refreshCookie(r);
        assertThat(
                jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE token_hash = ?", Integer.class, token))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE token_hash = ?", Integer.class,
                TokenService.hash(token))).isEqualTo(1);
        // The access token is in the body, not in the cookie.
        assertThat(bodyOf(r).get("access_token").asText()).isNotEqualTo(token);
    }

    @Test
    void registerTrimsAndLowercasesTheEmail() throws Exception {
        String email = uniqueEmail();
        MvcResult r = register("  " + email.toUpperCase() + "  ", "correct horse", UUID.randomUUID());
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        assertThat(bodyOf(r).get("user").get("email").asText()).isEqualTo(email);
    }

    @Test
    void registerRejectsAPasswordThatIsOnlySpaces() throws Exception {
        String email = uniqueEmail();
        MvcResult r = register(email, "        ", UUID.randomUUID());
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(bodyOf(r).get("code").asText()).isEqualTo("validation_failed");
        assertThat(bodyOf(r).get("detail").asText()).isEqualTo("Enter a password.");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ?", Integer.class, email)).isZero();
    }

    @Test
    void registeringTakenEmailReturns409EvenWithDifferentCase() throws Exception {
        String email = uniqueEmail();
        assertThat(register(email, "correct horse", UUID.randomUUID()).getResponse().getStatus()).isEqualTo(201);

        MvcResult again = register(email.toUpperCase(), "another pass", UUID.randomUUID());
        assertThat(again.getResponse().getStatus()).isEqualTo(409);
        assertThat(bodyOf(again).get("code").asText()).isEqualTo("email_in_use");
        assertThat(
                jdbc.queryForObject("SELECT count(*) FROM users WHERE lower(email) = lower(?)", Integer.class, email))
                .isEqualTo(1);
    }

    @Test
    void twoRegistrationsAtTheSameTimeMakeOneAccount() throws Exception {
        String email = uniqueEmail();
        var pool = Executors.newFixedThreadPool(2);
        try {
            List<Callable<Integer>> calls = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                UUID device = UUID.randomUUID();
                calls.add(() -> register(email, "correct horse", device).getResponse().getStatus());
            }
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : pool.invokeAll(calls))
                statuses.add(f.get());
            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        } finally {
            pool.shutdown();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ?", Integer.class, email))
                .isEqualTo(1);
    }

    @Test
    void registerRejectsBadInput() throws Exception {
        UUID device = UUID.randomUUID();
        MvcResult shortPassword = register(uniqueEmail(), "short", device);
        assertThat(shortPassword.getResponse().getStatus()).isEqualTo(400);
        assertThat(bodyOf(shortPassword).get("code").asText()).isEqualTo("validation_failed");
        assertThat(bodyOf(shortPassword).get("detail").asText()).isEqualTo("Password must be at least 8 characters.");

        assertThat(register("not-an-email", "correct horse", device).getResponse().getStatus()).isEqualTo(400);
        assertThat(register(uniqueEmail(), "x".repeat(73), device).getResponse().getStatus()).isEqualTo(400);
        assertThat(mvc.perform(json("/auth/register", "{\"email\":\"a@b.co\"}")).andReturn().getResponse().getStatus())
                .isEqualTo(400);
        assertThat(mvc.perform(json("/auth/register", "not json")).andReturn().getResponse().getStatus())
                .isEqualTo(400);
        // Nothing was created for any of them.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM devices WHERE id = ?", Integer.class, device)).isZero();
    }

    @Test
    void aDeviceOwnedByAnotherAccountIsRejectedAndLeavesNoAccountBehind() throws Exception {
        UUID device = UUID.randomUUID();
        assertThat(register(uniqueEmail(), "correct horse", device).getResponse().getStatus()).isEqualTo(201);

        String second = uniqueEmail();
        MvcResult r = register(second, "correct horse", device);
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ?", Integer.class, second)).isZero();
    }

    // ---- login ----

    @Test
    void loginWithRightPasswordSignsInAndRegistersTheNewDevice() throws Exception {
        String email = uniqueEmail();
        register(email, "correct horse", UUID.randomUUID());

        UUID phone = UUID.randomUUID();
        MvcResult r = mvc.perform(json("/auth/login", body(email, "correct horse", phone, "Phone"))).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(bodyOf(r).get("access_token").asText()).isNotBlank();
        assertThat(refreshCookie(r)).isNotBlank();
        assertThat(jdbc.queryForObject("SELECT name FROM devices WHERE id = ?", String.class, phone))
                .isEqualTo("Phone");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE device_id = ?", Integer.class, phone))
                .isEqualTo(1);
    }

    @Test
    void loginFromAKnownDeviceKeepsOneRowAndUpdatesLastSeen() throws Exception {
        String email = uniqueEmail();
        UUID device = UUID.randomUUID();
        register(email, "correct horse", device);
        jdbc.update("UPDATE devices SET last_seen_at = now() - interval '1 day' WHERE id = ?", device);

        assertThat(login(email.toUpperCase(), "correct horse", device).getResponse().getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM devices WHERE id = ?", Integer.class, device))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT last_seen_at > now() - interval '1 minute' FROM devices WHERE id = ?",
                Boolean.class, device)).isTrue();
    }

    @Test
    void loginRejectsAPasswordLongerThanBCryptReads() throws Exception {
        String email = uniqueEmail();
        UUID device = UUID.randomUUID();
        String password = "a".repeat(72);
        assertThat(register(email, password, device).getResponse().getStatus()).isEqualTo(201);

        // The extra byte used to be ignored, so this different password was accepted.
        MvcResult r = login(email, password + "b", UUID.randomUUID());
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(bodyOf(r).get("detail").asText()).isEqualTo("Password must be at most 72 bytes.");
        assertThat(r.getResponse().getCookie("refresh_token")).isNull();
        assertThat(login(email, password, device).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void signingInAgainRevokesThePreviousRefreshToken() throws Exception {
        String email = uniqueEmail();
        UUID device = UUID.randomUUID();
        String first = refreshCookie(register(email, "correct horse", device));
        String second = refreshCookie(login(email, "correct horse", device));

        assertThat(second).isNotEqualTo(first);
        assertThat(refresh(first).getResponse().getStatus()).isEqualTo(401);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM refresh_tokens WHERE device_id = ? AND revoked_at IS NULL",
                Integer.class, device)).isEqualTo(1);
        assertThat(refresh(second).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void wrongPasswordAndUnknownEmailGetTheSameAnswer() throws Exception {
        String email = uniqueEmail();
        register(email, "correct horse", UUID.randomUUID());

        MvcResult wrong = login(email, "wrong password", UUID.randomUUID());
        MvcResult unknown = login(uniqueEmail(), "wrong password", UUID.randomUUID());
        assertThat(wrong.getResponse().getStatus()).isEqualTo(401);
        assertThat(unknown.getResponse().getStatus()).isEqualTo(401);
        assertThat(wrong.getResponse().getContentAsString()).isEqualTo(unknown.getResponse().getContentAsString());
        assertThat(bodyOf(wrong).get("code").asText()).isEqualTo("invalid_credentials");
        assertThat(wrong.getResponse().getCookie("refresh_token")).isNull();
    }

    @Test
    void aDeletedAccountCannotLogIn() throws Exception {
        String email = uniqueEmail();
        register(email, "correct horse", UUID.randomUUID());
        jdbc.update("UPDATE users SET deleted_at = now() WHERE email = ?", email);
        assertThat(login(email, "correct horse", UUID.randomUUID()).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void manyWrongPasswordsLockTheEmail() throws Exception {
        String email = uniqueEmail();
        register(email, "correct horse", UUID.randomUUID());

        for (int i = 0; i < 5; i++) {
            assertThat(login(email, "wrong " + i, UUID.randomUUID()).getResponse().getStatus()).isEqualTo(401);
        }
        // Even the right password is refused while locked.
        MvcResult locked = login(email, "correct horse", UUID.randomUUID());
        assertThat(locked.getResponse().getStatus()).isEqualTo(429);
        assertThat(bodyOf(locked).get("code").asText()).isEqualTo("too_many_attempts");
        assertThat(Long.parseLong(locked.getResponse().getHeader("Retry-After"))).isBetween(1L, 300L);
        // Another email is not affected.
        assertThat(login(uniqueEmail(), "x", UUID.randomUUID()).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void aCorrectLoginClearsEarlierWrongTries() throws Exception {
        String email = uniqueEmail();
        register(email, "correct horse", UUID.randomUUID());
        for (int i = 0; i < 4; i++)
            login(email, "wrong " + i, UUID.randomUUID());
        assertThat(login(email, "correct horse", UUID.randomUUID()).getResponse().getStatus()).isEqualTo(200);
        for (int i = 0; i < 4; i++) {
            assertThat(login(email, "wrong " + i, UUID.randomUUID()).getResponse().getStatus()).isEqualTo(401);
        }
    }

    // ---- refresh ----

    @Test
    void refreshGivesANewAccessTokenAndReplacesTheCookie() throws Exception {
        UUID device = UUID.randomUUID();
        MvcResult first = register(uniqueEmail(), "correct horse", device);
        String oldToken = refreshCookie(first);

        MvcResult r = refresh(oldToken);
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(bodyOf(r).get("access_token").asText()).isNotBlank();
        assertThat(bodyOf(r).get("user").get("id").asText()).isEqualTo(bodyOf(first).get("user").get("id").asText());
        String newToken = refreshCookie(r);
        assertThat(newToken).isNotEqualTo(oldToken);
        assertThat(jdbc.queryForObject("SELECT device_id FROM refresh_tokens WHERE token_hash = ?", UUID.class,
                TokenService.hash(newToken))).isEqualTo(device);

        // The old token is spent. The new one works.
        assertThat(refresh(oldToken).getResponse().getStatus()).isEqualTo(401);
        assertThat(refresh(newToken).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void refreshFailsWithoutACookieWithAnUnknownTokenAndWhenExpired() throws Exception {
        MvcResult none = mvc.perform(post("/auth/refresh")).andReturn();
        assertThat(none.getResponse().getStatus()).isEqualTo(401);
        assertThat(bodyOf(none).get("code").asText()).isEqualTo("invalid_token");
        assertThat(refresh("made-up").getResponse().getStatus()).isEqualTo(401);

        String token = refreshCookie(register(uniqueEmail(), "correct horse", UUID.randomUUID()));
        jdbc.update("UPDATE refresh_tokens SET expires_at = now() - interval '1 second' WHERE token_hash = ?",
                TokenService.hash(token));
        assertThat(refresh(token).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void refreshFailsForADeletedAccount() throws Exception {
        String email = uniqueEmail();
        String token = refreshCookie(register(email, "correct horse", UUID.randomUUID()));
        jdbc.update("UPDATE users SET deleted_at = now() WHERE email = ?", email);
        assertThat(refresh(token).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void theSameTokenUsedTwiceAtOnceWorksOnlyOnce() throws Exception {
        String token = refreshCookie(register(uniqueEmail(), "correct horse", UUID.randomUUID()));
        var pool = Executors.newFixedThreadPool(2);
        try {
            List<Callable<Integer>> calls = List.of(
                    () -> refresh(token).getResponse().getStatus(),
                    () -> refresh(token).getResponse().getStatus());
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : pool.invokeAll(calls))
                statuses.add(f.get());
            assertThat(statuses).containsExactlyInAnyOrder(200, 401);
        } finally {
            pool.shutdown();
        }
    }

    // ---- logout ----

    @Test
    void logoutRevokesTheRefreshTokenAndClearsTheCookie() throws Exception {
        String token = refreshCookie(register(uniqueEmail(), "correct horse", UUID.randomUUID()));

        MvcResult out = mvc.perform(post("/auth/logout").cookie(new Cookie("refresh_token", token))).andReturn();
        assertThat(out.getResponse().getStatus()).isEqualTo(204);
        assertThat(out.getResponse().getHeader(HttpHeaders.SET_COOKIE)).contains("Max-Age=0", "Path=/auth");
        assertThat(jdbc.queryForObject("SELECT revoked_at IS NOT NULL FROM refresh_tokens WHERE token_hash = ?",
                Boolean.class, TokenService.hash(token))).isTrue();
        assertThat(refresh(token).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void loggingOutTwiceOrWithoutACookieIsHarmless() throws Exception {
        String token = refreshCookie(register(uniqueEmail(), "correct horse", UUID.randomUUID()));
        for (int i = 0; i < 2; i++) {
            assertThat(mvc.perform(post("/auth/logout").cookie(new Cookie("refresh_token", token))).andReturn()
                    .getResponse().getStatus()).isEqualTo(204);
        }
        assertThat(mvc.perform(post("/auth/logout")).andReturn().getResponse().getStatus()).isEqualTo(204);
    }

    @Test
    void loggingOutOneDeviceLeavesTheOtherSignedIn() throws Exception {
        String email = uniqueEmail();
        String laptop = refreshCookie(register(email, "correct horse", UUID.randomUUID()));
        String phone = refreshCookie(login(email, "correct horse", UUID.randomUUID()));

        mvc.perform(post("/auth/logout").cookie(new Cookie("refresh_token", laptop))).andReturn();
        assertThat(refresh(laptop).getResponse().getStatus()).isEqualTo(401);
        assertThat(refresh(phone).getResponse().getStatus()).isEqualTo(200);
    }

    // ---- error bodies are ProblemDetail ----

    private static final java.util.regex.Pattern UUID_TEXT = java.util.regex.Pattern
            .compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private void assertProblem(MvcResult r, int status, String code, String detail, String... forbidden)
            throws Exception {
        assertThat(r.getResponse().getStatus()).isEqualTo(status);
        assertThat(r.getResponse().getContentType()).startsWith("application/problem+json");
        JsonNode body = bodyOf(r);
        assertThat(body.get("status").asInt()).isEqualTo(status);
        assertThat(body.get("code").asText()).isEqualTo(code);
        assertThat(body.get("detail").asText()).isEqualTo(detail);
        assertThat(body.has("message")).isFalse();
        String text = r.getResponse().getContentAsString();
        assertThat(UUID_TEXT.matcher(text).find()).as("no id in the body").isFalse();
        for (String f : forbidden)
            assertThat(text).doesNotContain(f);
    }

    @Test
    void conflictAndValidationErrorsAreProblemDetails() throws Exception {
        String email = uniqueEmail();
        register(email, "correct horse", UUID.randomUUID());
        assertProblem(register(email, "correct horse", UUID.randomUUID()), 409, "email_in_use",
                "That email already has an account.", email, "Exception", "SQL", "constraint");
        assertProblem(register(uniqueEmail(), "short", UUID.randomUUID()), 400, "validation_failed",
                "Password must be at least 8 characters.");
        assertProblem(mvc.perform(json("/auth/register", "not json")).andReturn(), 400, "validation_failed",
                "The request is not valid.", "Exception", "JSON");
    }

    @Test
    void loginRefreshAndUnauthorizedErrorsAreProblemDetails() throws Exception {
        String email = uniqueEmail();
        register(email, "correct horse", UUID.randomUUID());
        assertProblem(login(email, "wrong password", UUID.randomUUID()), 401, "invalid_credentials",
                "Email or password is wrong.", email);
        assertProblem(mvc.perform(post("/auth/refresh")).andReturn(), 401, "invalid_token", "Please log in again.");
        assertProblem(mvc.perform(get("/sync/pull")).andReturn(), 401, "unauthorized", "Sign in again.");
        for (int i = 0; i < 4; i++)
            login(email, "wrong " + i, UUID.randomUUID());
        assertProblem(login(email, "correct horse", UUID.randomUUID()), 429, "too_many_attempts",
                "Too many tries. Try again in a few minutes.", email);
    }

    @Test
    void frameworkErrorsGetAGenericProblemDetail() throws Exception {
        MvcResult r = mvc.perform(get("/auth/login")).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(405);
        assertThat(r.getResponse().getContentType()).startsWith("application/problem+json");
        assertThat(bodyOf(r).get("detail").asText()).isEqualTo("The request is not valid.");
        assertThat(bodyOf(r).has("instance")).isFalse();
    }

    // ---- logs ----

    @Test
    void logsNameTheEventAndNothingSecret() throws Exception {
        Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        root.addAppender(logs);
        try {
            String email = uniqueEmail();
            UUID device = UUID.randomUUID();
            MvcResult reg = register(email, "correct horse", device);
            String token = refreshCookie(reg);
            register(email, "correct horse", UUID.randomUUID());
            register(uniqueEmail(), "correct horse", device);
            login(email, "wrong password", UUID.randomUUID());
            MvcResult in = login(email, "correct horse", device);
            refresh(refreshCookie(in));
            refresh("made-up");
            mvc.perform(post("/auth/logout").cookie(new Cookie("refresh_token", token))).andReturn();
            String userId = bodyOf(reg).get("user").get("id").asText();
            String access = bodyOf(reg).get("access_token").asText();
            String hash = jdbc.queryForObject("SELECT password_hash FROM users WHERE id = ?", String.class,
                    UUID.fromString(userId));

            assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                    .contains("register succeeded", "register rejected: email in use", "login failed",
                            "login succeeded", "refresh succeeded", "refresh rejected", "logout");
            for (ILoggingEvent e : logs.list) {
                String line = e.getFormattedMessage() + " " + e.getThrowableProxy();
                assertThat(line).doesNotContain(email, "correct horse", "wrong password", hash, token, access,
                        userId, device.toString(), TokenService.hash(token), "made-up");
                assertThat(UUID_TEXT.matcher(line).find()).as(line).isFalse();
            }
        } finally {
            root.detachAppender(logs);
        }
    }

    // ---- access to other endpoints ----

    @Test
    void protectedPathsNeedAValidAccessToken() throws Exception {
        MvcResult none = mvc.perform(get("/sync/pull")).andReturn();
        assertThat(none.getResponse().getStatus()).isEqualTo(401);

        MvcResult bad = mvc.perform(get("/sync/pull").header(HttpHeaders.AUTHORIZATION, "Bearer nonsense")).andReturn();
        assertThat(bad.getResponse().getStatus()).isEqualTo(401);
        assertThat(bodyOf(bad).get("code").asText()).isEqualTo("unauthorized");

        // A real token passes security. The endpoint itself comes in a later task, so
        // it is a 404 here.
        String access = bodyOf(register(uniqueEmail(), "correct horse", UUID.randomUUID())).get("access_token")
                .asText();
        MvcResult ok = mvc.perform(get("/sync/pull").header(HttpHeaders.AUTHORIZATION, "Bearer " + access)).andReturn();
        assertThat(ok.getResponse().getStatus()).isNotIn(401, 403);
    }
}
