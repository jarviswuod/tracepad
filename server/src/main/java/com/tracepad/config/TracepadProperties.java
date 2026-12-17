package com.tracepad.config;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Settings under `tracepad.*` in application.yaml. */
@ConfigurationProperties("tracepad")
public record TracepadProperties(Jwt jwt, Auth auth, Cors cors, @DefaultValue Mail mail, @DefaultValue Push push) {

        /** `secret` must be at least 32 bytes. Set it with TRACEPAD_JWT_SECRET. */
        public record Jwt(
                        String secret,
                        @DefaultValue("tracepad") String issuer,
                        @DefaultValue("15m") Duration accessTtl) {
        }

        public record Auth(
                        @DefaultValue("30d") Duration refreshTtl,
                        @DefaultValue("true") boolean cookieSecure,
                        @DefaultValue("5") int loginMaxAttempts,
                        @DefaultValue("5m") Duration loginLockout,
                        @DefaultValue("1h") Duration resetTtl) {
        }

        /**
         * `webBaseUrl` is where the web app runs. The reset link in the email points
         * there.
         */
        public record Mail(
                        @DefaultValue("no-reply@tracepad.local") String from,
                        @DefaultValue("http://localhost:5173") String webBaseUrl) {
        }

        /**
         * VAPID keys for the backup reminder push, base64url as made by
         * {@code npx web-push generate-vapid-keys}. With either key empty the
         * server sends no pushes. {@code subject} is a mailto: or https: contact
         * the push services can reach.
         */
        public record Push(
                        @DefaultValue("") String vapidPublicKey,
                        @DefaultValue("") String vapidPrivateKey,
                        @DefaultValue("mailto:admin@tracepad.local") String subject) {
                public boolean configured() {
                        return !vapidPublicKey.isBlank() && !vapidPrivateKey.isBlank();
                }
        }

        public record Cors(@DefaultValue({ "http://localhost:5173",
                        "http://localhost:4173" }) List<String> allowedOrigins) {
        }
}
