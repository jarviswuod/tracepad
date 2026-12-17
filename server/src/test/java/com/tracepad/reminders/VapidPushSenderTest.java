package com.tracepad.reminders;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import com.tracepad.config.TracepadProperties;

/**
 * The real sender, against a local stand-in for a push service: it signs with
 * VAPID, encrypts the payload, and hands back the push service's status. Needs
 * no database or Docker.
 */
class VapidPushSenderTest {

    private HttpServer server;
    private final AtomicReference<Headers> headers = new AtomicReference<>();
    private final AtomicReference<byte[]> body = new AtomicReference<>();
    private volatile int answer = 201;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            headers.set(exchange.getRequestHeaders());
            body.set(exchange.getRequestBody().readAllBytes());
            exchange.sendResponseHeaders(answer, -1);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static TracepadProperties props(String publicKey, String privateKey) {
        return new TracepadProperties(null, null, null, null,
                new TracepadProperties.Push(publicKey, privateKey, "mailto:admin@tracepad.local"));
    }

    private WebPushSubscription subscription() {
        KeyPair browser = ReminderPushJobTest.VapidKeys.newPair();
        byte[] auth = new byte[16];
        new SecureRandom().nextBytes(auth);
        String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/push/" + UUID.randomUUID();
        return new WebPushSubscription(UUID.randomUUID(), UUID.randomUUID(), endpoint,
                ReminderPushJobTest.VapidKeys.publicKey(browser),
                Base64.getUrlEncoder().withoutPadding().encodeToString(auth), OffsetDateTime.now());
    }

    @Test
    void sendsAnEncryptedVapidSignedPush() throws Exception {
        KeyPair vapid = ReminderPushJobTest.VapidKeys.newPair();
        String publicKey = ReminderPushJobTest.VapidKeys.publicKey(vapid);
        VapidPushSender sender = new VapidPushSender(
                props(publicKey, ReminderPushJobTest.VapidKeys.privateKey(vapid)));
        assertThat(sender.enabled()).isTrue();

        byte[] payload = "{\"note_id\":\"n\",\"title\":\"Call mum\"}".getBytes(StandardCharsets.UTF_8);
        int status = sender.send(subscription(), payload);

        assertThat(status).isEqualTo(201);
        Headers got = headers.get();
        assertThat(got.getFirst("Content-Encoding")).isEqualTo("aes128gcm");
        assertThat(got.getFirst("TTL")).isEqualTo("3600");
        assertThat(got.getFirst("Authorization")).startsWith("vapid t=").contains("k=" + publicKey);
        // Encrypted: the title never travels in the clear.
        assertThat(new String(body.get(), StandardCharsets.ISO_8859_1)).doesNotContain("Call mum");
        assertThat(body.get().length).isGreaterThan(payload.length);
    }

    @Test
    void handsBackTheStatusOfAGoneSubscription() throws Exception {
        KeyPair vapid = ReminderPushJobTest.VapidKeys.newPair();
        VapidPushSender sender = new VapidPushSender(props(ReminderPushJobTest.VapidKeys.publicKey(vapid),
                ReminderPushJobTest.VapidKeys.privateKey(vapid)));
        answer = 410;
        assertThat(sender.send(subscription(), new byte[] { '{', '}' })).isEqualTo(410);
    }

    @Test
    void withoutKeysItIsOffAndSendsNothing() throws Exception {
        VapidPushSender sender = new VapidPushSender(props("", ""));
        assertThat(sender.enabled()).isFalse();
        assertThatThrownBy(() -> sender.send(subscription(), new byte[0])).isInstanceOf(IllegalStateException.class);
        assertThat(headers.get()).isNull();
    }
}
