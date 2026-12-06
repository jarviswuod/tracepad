package com.tracepad.config;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Settings under `tracepad.*` in application.yaml. */
@ConfigurationProperties("tracepad")
public record TracepadProperties(Jwt jwt, Auth auth, Cors cors) {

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
                        @DefaultValue("5m") Duration loginLockout) {
        }

        public record Cors(@DefaultValue({ "http://localhost:5173",
                        "http://localhost:4173" }) List<String> allowedOrigins) {
        }
}
