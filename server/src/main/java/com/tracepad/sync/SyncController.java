package com.tracepad.sync;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.tracepad.common.ApiException;
import com.tracepad.sync.PushDtos.PushRequest;
import com.tracepad.sync.PushDtos.PushResponse;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/sync")
class SyncController {
    private final PushService push;

    SyncController(PushService push) {
        this.push = push;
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
}
