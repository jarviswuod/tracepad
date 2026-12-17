package com.tracepad.auth;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.tracepad.auth.AuthDtos.PasswordResetConfirmRequest;
import com.tracepad.auth.AuthDtos.PasswordResetRequest;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/auth/password-reset")
class PasswordResetController {
    private final AuthService service;

    PasswordResetController(AuthService service) {
        this.service = service;
    }

    @PostMapping("/request")
    ResponseEntity<Void> request(@Valid @RequestBody PasswordResetRequest req) {
        service.requestPasswordReset(req);
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/confirm")
    ResponseEntity<Void> confirm(@Valid @RequestBody PasswordResetConfirmRequest req) {
        service.confirmPasswordReset(req);
        return ResponseEntity.noContent().build();
    }
}
