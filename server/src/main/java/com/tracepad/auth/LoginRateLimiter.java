package com.tracepad.auth;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalLong;

import org.springframework.stereotype.Component;

import com.tracepad.config.TracepadProperties;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;

/**
 * Locks an email after too many wrong passwords. Each wrong try uses one token.
 * The bucket
 * refills all at once after the lockout. A correct login clears it. Buckets
 * live in memory,
 * capped so random emails cannot grow the map without limit.
 */
@Component
class LoginRateLimiter {

    private static final int MAX_TRACKED_EMAILS = 10_000;

    private final TracepadProperties.Auth config;
    private final Map<String, Bucket> buckets = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Bucket> eldest) {
            return size() > MAX_TRACKED_EMAILS;
        }
    };

    LoginRateLimiter(TracepadProperties props) {
        this.config = props.auth();
    }

    /** Seconds to wait when this email is locked, empty when a try is allowed. */
    OptionalLong lockedFor(String email) {
        Bucket bucket;
        synchronized (buckets) {
            bucket = buckets.get(email);
        }
        if (bucket == null)
            return OptionalLong.empty();
        var probe = bucket.estimateAbilityToConsume(1);
        if (probe.canBeConsumed())
            return OptionalLong.empty();
        return OptionalLong.of(Math.max(1, (probe.getNanosToWaitForRefill() + 999_999_999L) / 1_000_000_000L));
    }

    void recordFailure(String email) {
        Bucket bucket;
        synchronized (buckets) {
            bucket = buckets.computeIfAbsent(email, k -> Bucket.builder()
                    .addLimit(Bandwidth.builder()
                            .capacity(config.loginMaxAttempts())
                            .refillIntervally(config.loginMaxAttempts(), config.loginLockout())
                            .build())
                    .build());
        }
        bucket.tryConsume(1);
    }

    void reset(String email) {
        synchronized (buckets) {
            buckets.remove(email);
        }
    }
}
