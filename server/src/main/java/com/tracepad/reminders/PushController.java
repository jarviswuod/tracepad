package com.tracepad.reminders;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tracepad.auth.DeviceRepository;
import com.tracepad.common.ApiException;
import com.tracepad.config.TracepadProperties;
import com.tracepad.user.UserRepository;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Lets a browser sign up for the backup reminder push. */
@RestController
@RequestMapping("/push")
class PushController {

    private final TracepadProperties props;
    private final DeviceRepository devices;
    private final UserRepository users;
    private final WebPushSubscriptionRepository subscriptions;
    private final Clock clock;

    PushController(TracepadProperties props, DeviceRepository devices, UserRepository users,
            WebPushSubscriptionRepository subscriptions, Clock clock) {
        this.props = props;
        this.devices = devices;
        this.users = users;
        this.subscriptions = subscriptions;
        this.clock = clock;
    }

    record VapidKeyResponse(@JsonProperty("public_key") String publicKey) {
    }

    record Keys(
            @NotBlank(message = "The subscription keys are missing.") @Size(max = 256, message = "The subscription keys are not valid.") @Pattern(regexp = "[A-Za-z0-9_\\-=]+", message = "The subscription keys are not valid.") String p256dh,
            @NotBlank(message = "The subscription keys are missing.") @Size(max = 256, message = "The subscription keys are not valid.") @Pattern(regexp = "[A-Za-z0-9_\\-=]+", message = "The subscription keys are not valid.") String auth) {
    }

    record SubscriptionRequest(
            @NotNull(message = "Device is required.") @JsonProperty("device_id") UUID deviceId,
            @NotBlank(message = "The push address is missing.") @Size(max = 2048, message = "The push address is not valid.") @Pattern(regexp = "https://\\S+", message = "The push address is not valid.") String endpoint,
            @NotNull(message = "The subscription keys are missing.") @Valid Keys keys) {
    }

    /** The public half of the VAPID key pair, for {@code pushManager.subscribe}. */
    @GetMapping("/vapid-key")
    VapidKeyResponse vapidKey() {
        if (!props.push().configured()) {
            throw unavailable();
        }
        return new VapidKeyResponse(props.push().vapidPublicKey());
    }

    /**
     * Saves this browser's subscription for the device. Sending it again changes
     * nothing.
     */
    @PostMapping("/subscriptions")
    ResponseEntity<Void> subscribe(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody SubscriptionRequest req) {
        UUID userId = userId(jwt);
        if (!props.push().configured()) {
            throw unavailable();
        }
        if (users.findByIdAndDeletedAtIsNull(userId).isEmpty()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "account_deleted",
                    "This account was deleted. Please log out.");
        }
        if (!devices.existsByIdAndUserId(req.deviceId(), userId)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "validation_failed", "This device is not registered.");
        }
        subscriptions.upsert(UUID.randomUUID(), req.deviceId(), req.endpoint(), req.keys().p256dh(),
                req.keys().auth(), OffsetDateTime.now(clock));
        return ResponseEntity.noContent().build();
    }

    private static ApiException unavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "push_unavailable",
                "Reminders with the tab closed aren't set up on this server.");
    }

    private static UUID userId(Jwt jwt) {
        try {
            return UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "unauthorized", "Sign in again.");
        }
    }
}
