package com.tracepad.sync;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.tracepad.common.ApiException;
import com.tracepad.sync.PullDtos.PullResponse;
import com.tracepad.sync.PushDtos.PushRequest;
import com.tracepad.sync.PushDtos.PushResponse;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/sync")
class SyncController {
    private static final int DEFAULT_LIMIT = 200;
    private static final int MAX_LIMIT = 500;

    private final PushService push;
    private final PullService pull;

    SyncController(PushService push, PullService pull) {
        this.push = push;
        this.pull = pull;
    }

    @PostMapping("/push")
    PushResponse push(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PushRequest request) {
        UUID userId;
        try {
            userId = UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "unauthorized", "Sign in again.");
        }
        return push.push(userId, request);
    }

    @GetMapping("/pull")
    PullResponse pull(@AuthenticationPrincipal Jwt jwt, @RequestParam("device_id") UUID deviceId,
            @RequestParam("since") long since, @RequestParam(name = "limit", required = false) Integer limit) {
        if (since < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "validation_failed", "The bookmark can't be negative.");
        }
        int size = limit == null ? DEFAULT_LIMIT : limit;
        if (size < 1 || size > MAX_LIMIT) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "validation_failed", "Ask for between 1 and 500 rows.");
        }
        return pull.pull(userId(jwt), deviceId, since, size);
    }

    private static UUID userId(Jwt jwt) {
        try {
            return UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "unauthorized", "Sign in again.");
        }
    }
}
