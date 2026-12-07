package com.tracepad.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.bcrypt.BCrypt;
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

/** Forgot password: the emailed link, its one use, its expiry and the logout of every device. */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class PasswordResetApiTest {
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
    @MockBean
    JavaMailSender mailSender;

    private final ObjectMapper json = new ObjectMapper();
    private static final Pattern LINK = Pattern.compile("http://localhost:5173/reset-password\\?token=([\\w-]+)");

    @BeforeEach
    void clearMail() {
        reset(mailSender);
    }

    private static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@example.com";
    }

    private MvcResult postJson(String path, String body) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
    }

    private MvcResult register(String email, String password, UUID device) throws Exception {
        return postJson("/auth/register", """
                {"email":"%s","password":"%s","device_id":"%s","device_name":"Laptop","platform":"web"}
                """.formatted(email, password, device));
    }

    private MvcResult login(String email, String password) throws Exception {
        return postJson("/auth/login", """
                {"email":"%s","password":"%s","device_id":"%s","device_name":"Laptop","platform":"web"}
                """.formatted(email, password, UUID.randomUUID()));
    }

    private MvcResult requestReset(String email) throws Exception {
        return postJson("/auth/password-reset/request", "{\"email\":\"%s\"}".formatted(email));
    }

    private MvcResult confirm(String token, String password) throws Exception {
        return postJson("/auth/password-reset/confirm",
                "{\"token\":\"%s\",\"new_password\":\"%s\"}".formatted(token, password));
    }

    private static String refreshCookie(MvcResult r) {
        return r.getResponse().getCookie("refresh_token").getValue();
    }

    private MvcResult refresh(String token) throws Exception {
        return mvc.perform(post("/auth/refresh").cookie(new Cookie("refresh_token", token))).andReturn();
    }

    /** The one email the mock was asked to send. */
    private SimpleMailMessage sentMail() {
        ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(sent.capture());
        return sent.getValue();
    }

    private static String tokenIn(SimpleMailMessage mail) {
        Matcher m = LINK.matcher(mail.getText());
        assertThat(m.find()).as("reset link in the email").isTrue();
        return m.group(1);
    }

    private UUID userId(String email) {
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
    }

    private JsonNode body(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString());
    }

    // ---- the email ----

    @Test
    void aKnownEmailGetsOneEmailWithALink() throws Exception {
        String email = uniqueEmail();
        register(email, "correct horse", UUID.randomUUID());
        MvcResult r = requestReset(email.toUpperCase());
        assertThat(r.getResponse().getStatus()).isEqualTo(202);
        SimpleMailMessage mail = sentMail();
        assertThat(mail.getTo()).containsExactly(email);
        assertThat(mail.getFrom()).isEqualTo("no-reply@tracepad.local");
        assertThat(mail.getText()).contains("expires in 60 minutes");
        assertThat(tokenIn(mail)).hasSizeGreaterThanOrEqualTo(40);
    }

    @Test
    void onlyAHashOfTheTokenIsStoredAndItExpiresInAnHour() throws Exception {
        String email = uniqueEmail();
        register(email, "correct horse", UUID.randomUUID());
        requestReset(email);
        String token = tokenIn(sentMail());
        var rows = jdbc.queryForList(
                "SELECT token_hash, used_at, extract(epoch FROM expires_at - now()) AS left FROM password_reset_tokens WHERE user_id = ?",
                userId(email));
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("token_hash")).isEqualTo(TokenService.hash(token)).isNotEqualTo(token);
        assertThat(rows.get(0).get("used_at")).isNull();
        assertThat(((Number) rows.get(0).get("left")).doubleValue()).isBetween(3500.0, 3600.0);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM password_reset_tokens WHERE token_hash = ?",
                Integer.class, token)).isZero();
    }

    @Test
    void anUnknownOrDeletedEmailGetsTheSameAnswerAndNoEmail() throws Exception {
        String gone = uniqueEmail();
        register(gone, "correct horse", UUID.randomUUID());
        jdbc.update("UPDATE users SET deleted_at = now() WHERE email = ?", gone);
        for (String email : new String[] { uniqueEmail(), gone }) {
            MvcResult r = requestReset(email);
            assertThat(r.getResponse().getStatus()).isEqualTo(202);
            assertThat(r.getResponse().getContentAsString()).isEmpty();
        }
        verify(mailSender, never()).send(any(SimpleMailMessage.class));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM password_reset_tokens WHERE user_id = ?",
                Integer.class, userId(gone))).isZero();
    }

    @Test
    void aBadEmailIsRejected() throws Exception {
        MvcResult r = requestReset("not-an-email");
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(body(r).get("code").asText()).isEqualTo("validation_failed");
        verify(mailSender, never()).send(any(SimpleMailMessage.class));
    }

    @Test
    void aMailFailureStillAnswers202() throws Exception {
        String email = uniqueEmail();
        register(email, "correct horse", UUID.randomUUID());
        doThrow(new MailSendException("smtp down " + email)).when(mailSender).send(any(SimpleMailMessage.class));
        MvcResult r = requestReset(email);
        assertThat(r.getResponse().getStatus()).isEqualTo(202);
        assertThat(r.getResponse().getContentAsString()).doesNotContain("smtp");
    }

    // ---- the link ----

    @Test
    void theLinkSetsANewPasswordAndWorksOnce() throws Exception {
        String email = uniqueEmail();
        register(email, "old password", UUID.randomUUID());
        requestReset(email);
        String token = tokenIn(sentMail());

        MvcResult ok = confirm(token, "new password");
        assertThat(ok.getResponse().getStatus()).isEqualTo(204);
        String hash = jdbc.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, email);
        assertThat(BCrypt.checkpw("new password", hash)).isTrue();
        assertThat(login(email, "old password").getResponse().getStatus()).isEqualTo(401);
        assertThat(login(email, "new password").getResponse().getStatus()).isEqualTo(200);

        MvcResult again = confirm(token, "another password");
        assertThat(again.getResponse().getStatus()).isEqualTo(410);
        assertThat(body(again).get("code").asText()).isEqualTo("invalid_token");
        assertThat(body(again).get("detail").asText()).isEqualTo("This reset link has expired or was already used.");
        assertThat(login(email, "new password").getResponse().getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT used_at IS NOT NULL FROM password_reset_tokens WHERE user_id = ?",
                Boolean.class, userId(email))).isTrue();
    }

    @Test
    void anExpiredLinkFailsAndChangesNothing() throws Exception {
        String email = uniqueEmail();
        register(email, "old password", UUID.randomUUID());
        requestReset(email);
        String token = tokenIn(sentMail());
        jdbc.update("UPDATE password_reset_tokens SET expires_at = now() - interval '1 second' WHERE user_id = ?",
                userId(email));
        MvcResult r = confirm(token, "new password");
        assertThat(r.getResponse().getStatus()).isEqualTo(410);
        assertThat(body(r).get("code").asText()).isEqualTo("invalid_token");
        assertThat(login(email, "old password").getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void anUnknownTokenFails() throws Exception {
        MvcResult r = confirm("made-up-token", "new password");
        assertThat(r.getResponse().getStatus()).isEqualTo(410);
        assertThat(body(r).get("code").asText()).isEqualTo("invalid_token");
    }

    @Test
    void aBadNewPasswordIsRejectedWithoutUsingUpTheLink() throws Exception {
        String email = uniqueEmail();
        register(email, "old password", UUID.randomUUID());
        requestReset(email);
        String token = tokenIn(sentMail());
        assertThat(confirm(token, "short").getResponse().getStatus()).isEqualTo(400);
        assertThat(confirm(token, "        ").getResponse().getStatus()).isEqualTo(400);
        assertThat(confirm(token, "x".repeat(73)).getResponse().getStatus()).isEqualTo(400);
        assertThat(confirm(token, "new password").getResponse().getStatus()).isEqualTo(204);
    }

    @Test
    void theSameLinkUsedTwiceAtOnceWorksOnlyOnce() throws Exception {
        String email = uniqueEmail();
        register(email, "old password", UUID.randomUUID());
        requestReset(email);
        String token = tokenIn(sentMail());
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(() -> confirm(token, "password one").getResponse().getStatus());
            var b = pool.submit(() -> confirm(token, "password two").getResponse().getStatus());
            assertThat(java.util.List.of(a.get(), b.get())).containsExactlyInAnyOrder(204, 410);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aNewerLinkRetiresTheOlderOneWhenOneIsUsed() throws Exception {
        String email = uniqueEmail();
        register(email, "old password", UUID.randomUUID());
        requestReset(email);
        requestReset(email);
        ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender, times(2)).send(sent.capture());
        String first = tokenIn(sent.getAllValues().get(0));
        String second = tokenIn(sent.getAllValues().get(1));
        assertThat(confirm(second, "new password").getResponse().getStatus()).isEqualTo(204);
        assertThat(confirm(first, "other password").getResponse().getStatus()).isEqualTo(410);
    }

    @Test
    void aLinkForAnAccountDeletedSinceFailsAndIsNotUsedUp() throws Exception {
        String email = uniqueEmail();
        register(email, "old password", UUID.randomUUID());
        requestReset(email);
        String token = tokenIn(sentMail());
        jdbc.update("UPDATE users SET deleted_at = now() WHERE email = ?", email);
        assertThat(confirm(token, "new password").getResponse().getStatus()).isEqualTo(410);
        assertThat(jdbc.queryForObject("SELECT used_at IS NULL FROM password_reset_tokens WHERE user_id = ?",
                Boolean.class, userId(email))).isTrue();
    }

    // ---- sessions ----

    @Test
    void aResetRevokesEveryRefreshTokenOnEveryDevice() throws Exception {
        String email = uniqueEmail();
        String laptop = refreshCookie(register(email, "old password", UUID.randomUUID()));
        String phone = refreshCookie(login(email, "old password"));
        UUID user = userId(email);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM refresh_tokens WHERE user_id = ? AND revoked_at IS NULL", Integer.class, user))
                .isEqualTo(2);
        requestReset(email);
        confirm(tokenIn(sentMail()), "new password");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM refresh_tokens WHERE user_id = ? AND revoked_at IS NULL", Integer.class, user))
                .isZero();
        assertThat(refresh(laptop).getResponse().getStatus()).isEqualTo(401);
        assertThat(refresh(phone).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void aRejectedResetLeavesSessionsAlone() throws Exception {
        String email = uniqueEmail();
        String laptop = refreshCookie(register(email, "old password", UUID.randomUUID()));
        confirm("made-up-token", "new password");
        assertThat(refresh(laptop).getResponse().getStatus()).isEqualTo(200);
    }

    // ---- errors and logs ----

    @Test
    void logsNameTheEventAndNothingSecret() throws Exception {
        Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        root.addAppender(logs);
        try {
            String email = uniqueEmail();
            register(email, "old password", UUID.randomUUID());
            requestReset(uniqueEmail());
            requestReset(email);
            String token = tokenIn(sentMail());
            confirm("made-up-token", "new password");
            confirm(token, "new password");
            assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage).contains(
                    "password reset requested: no account", "password reset email sent",
                    "password reset rejected", "password reset succeeded");
            for (ILoggingEvent e : logs.list) {
                String line = e.getFormattedMessage() + " " + e.getThrowableProxy();
                assertThat(line).doesNotContain(email, token, TokenService.hash(token), "new password",
                        "old password", "made-up-token");
            }
        } finally {
            root.detachAppender(logs);
        }
    }

    @Test
    void theErrorBodyIsAProblemDetailWithoutTheTokenOrAnId() throws Exception {
        MvcResult r = confirm("made-up-token", "new password");
        assertThat(r.getResponse().getContentType()).startsWith("application/problem+json");
        String text = r.getResponse().getContentAsString();
        assertThat(text).doesNotContain("made-up-token", "new password");
        assertThat(text).doesNotContainPattern("[0-9a-f]{8}-[0-9a-f]{4}-");
    }
}
