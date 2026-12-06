package com.tracepad.auth;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.OptionalLong;
import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tracepad.auth.AuthDtos.AuthResponse;
import com.tracepad.auth.AuthDtos.LoginRequest;
import com.tracepad.auth.AuthDtos.RegisterRequest;
import com.tracepad.auth.AuthDtos.Session;
import com.tracepad.auth.AuthDtos.UserDto;
import com.tracepad.common.ApiException;
import com.tracepad.config.TracepadProperties;
import com.tracepad.user.UserRepository;
import com.tracepad.user.UserRepository.UserRow;

@Service
class AuthService {

    /**
     * BCrypt reads only the first 72 bytes, so a longer password would be silently
     * cut.
     */
    private static final int BCRYPT_MAX_BYTES = 72;

    private final UserRepository users;
    private final DeviceRepository devices;
    private final RefreshTokenRepository refreshTokens;
    private final TokenService tokens;
    private final LoginRateLimiter limiter;
    private final PasswordEncoder encoder;
    private final TracepadProperties props;
    private final Clock clock;
    /**
     * Checked when the email is unknown, so a miss takes as long as a wrong
     * password.
     */
    private final String dummyHash;

    AuthService(UserRepository users, DeviceRepository devices, RefreshTokenRepository refreshTokens,
            TokenService tokens, LoginRateLimiter limiter, PasswordEncoder encoder,
            TracepadProperties props, Clock clock) {
        this.users = users;
        this.devices = devices;
        this.refreshTokens = refreshTokens;
        this.tokens = tokens;
        this.limiter = limiter;
        this.encoder = encoder;
        this.props = props;
        this.clock = clock;
        this.dummyHash = encoder.encode("not-a-real-password");
    }

    @Transactional
    Session register(RegisterRequest req) {
        if (req.password().getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            throw validation("Password must be at most 72 bytes.");
        }
        String email = normalize(req.email());
        UUID userId = UUID.randomUUID();
        OffsetDateTime now = now();
        if (!users.insert(userId, email, encoder.encode(req.password()), now)) {
            throw new ApiException(HttpStatus.CONFLICT, "email_in_use", "That email already has an account.");
        }
        return startSession(new UserRow(userId, email, null), req.deviceId(), req.deviceName(), req.platform(), now);
    }

    @Transactional
    Session login(LoginRequest req) {
        String email = normalize(req.email());
        OptionalLong locked = limiter.lockedFor(email);
        if (locked.isPresent()) {
            HttpHeaders headers = new HttpHeaders();
            headers.set(HttpHeaders.RETRY_AFTER, Long.toString(locked.getAsLong()));
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "too_many_attempts",
                    "Too many tries. Try again in a few minutes.", headers);
        }
        UserRow user = users.findActiveByEmail(email).orElse(null);
        boolean ok = encoder.matches(req.password(), user != null ? user.passwordHash() : dummyHash) && user != null;
        if (!ok) {
            limiter.recordFailure(email);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "invalid_credentials", "Email or password is wrong.");
        }
        limiter.reset(email);
        return startSession(user, req.deviceId(), req.deviceName(), req.platform(), now());
    }

    /** Swaps a live refresh token for a new one and a new access token. */
    @Transactional
    Session refresh(String refreshToken) {
        OffsetDateTime now = now();
        var owner = refreshToken == null ? null
                : refreshTokens.revokeLive(TokenService.hash(refreshToken), now).orElse(null);
        UserRow user = owner == null ? null : users.findActiveById(owner.userId()).orElse(null);
        if (user == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "invalid_token", "Please log in again.");
        }
        devices.touch(owner.deviceId(), now);
        return issue(user, owner.deviceId(), now);
    }

    @Transactional
    void logout(String refreshToken) {
        if (refreshToken != null)
            refreshTokens.revoke(TokenService.hash(refreshToken), now());
    }

    private Session startSession(UserRow user, UUID deviceId, String deviceName, String platform, OffsetDateTime now) {
        if (!devices.register(deviceId, user.id(), deviceName.trim(), platform, now)) {
            // Rolls back a registration too, so no account is left behind by a bad request.
            throw validation("This device is already used by another account.");
        }
        return issue(user, deviceId, now);
    }

    private Session issue(UserRow user, UUID deviceId, OffsetDateTime now) {
        String refreshToken = tokens.newRefreshToken();
        refreshTokens.insert(user.id(), deviceId, TokenService.hash(refreshToken), now.plus(props.auth().refreshTtl()));
        var body = new AuthResponse(tokens.newAccessToken(user.id()), tokens.accessTtlSeconds(),
                new UserDto(user.id(), user.email()));
        return new Session(body, refreshToken);
    }

    private static ApiException validation(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "validation_failed", message);
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private OffsetDateTime now() {
        return OffsetDateTime.now(clock);
    }
}
