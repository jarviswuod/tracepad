package com.tracepad.reminders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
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
 * A server with no VAPID keys still starts, says push is off, and the job sends
 * nothing.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class PushUnavailableTest {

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
        PushSender sender;

        @Autowired
        ReminderPushJob job;

        private final ObjectMapper json = new ObjectMapper();

        @Test
        void withoutKeysTheEndpointsAnswerPushUnavailable() throws Exception {
                UUID device = UUID.randomUUID();
                MvcResult reg = mvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                                {"email":"nopush-%s@example.com","password":"correct horse","device_id":"%s","device_name":"Laptop","platform":"web"}
                                                """
                                                .formatted(UUID.randomUUID(), device)))
                                .andReturn();
                String token = json.readTree(reg.getResponse().getContentAsString()).get("access_token").asText();

                MvcResult key = mvc.perform(get("/push/vapid-key").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                                .andReturn();
                assertThat(key.getResponse().getStatus()).isEqualTo(503);
                JsonNode body = json.readTree(key.getResponse().getContentAsString());
                assertThat(body.get("code").asText()).isEqualTo("push_unavailable");
                assertThat(body.get("detail").asText())
                                .isEqualTo("Reminders with the tab closed aren't set up on this server.");

                MvcResult sub = mvc.perform(post("/push/subscriptions").contentType(MediaType.APPLICATION_JSON)
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                                .content("""
                                                {"device_id":"%s","endpoint":"https://push.example.test/a","keys":{"p256dh":"BKey","auth":"auth"}}
                                                """
                                                .formatted(device)))
                                .andReturn();
                assertThat(sub.getResponse().getStatus()).isEqualTo(503);

                assertThat(sender.enabled()).isFalse();
                job.run();
        }
}
