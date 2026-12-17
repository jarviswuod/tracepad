package com.tracepad.auth;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.OptionalLong;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tracepad.auth.AuthDtos.AuthResponse;
import com.tracepad.auth.AuthDtos.LoginRequest;
import com.tracepad.auth.AuthDtos.PasswordResetConfirmRequest;
import com.tracepad.auth.AuthDtos.PasswordResetRequest;
import com.tracepad.auth.AuthDtos.RegisterRequest;
import com.tracepad.auth.AuthDtos.Session;
import com.tracepad.auth.AuthDtos.UserDto;
import com.tracepad.common.ApiException;
import com.tracepad.config.TracepadProperties;
import com.tracepad.user.User;
import com.tracepad.user.UserRepository;

import lombok.extern.slf4j.Slf4j;

@Slf4j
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
    private final PasswordResetTokenRepository resetTokens;
    private final PasswordResetMailer mailer;
    /**
     * Checked when the email is unknown, so a miss takes as long as a wrong
     * password.
     */
    private final String dummyHash;

    AuthService(UserRepository users, DeviceRepository devices, RefreshTokenRepository refreshTokens,
            TokenService tokens, LoginRateLimiter limiter, PasswordEncoder encoder,
            TracepadProperties props, Clock clock, PasswordResetTokenRepository resetTokens,
            PasswordResetMailer mailer) {
        this.users = users;
        this.devices = devices;
        this.refreshTokens = refreshTokens;
        this.tokens = tokens;
        this.limiter = limiter;
        this.encoder = encoder;
        this.props = props;
        this.clock = clock;
        this.resetTokens = resetTokens;
        this.mailer = mailer;
        this.dummyHash = encoder.encode("not-a-real-password");
    }

    @Transactional
    Session register(RegisterRequest req) {
        // Eight spaces pass the length check and then fail login, which refuses a blank password.
        if (req.password().isBlank()) {
            throw validation("Enter a password.");
        }
        if (req.password().getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            throw validation("Password must be at most 72 bytes.");
        }
        String email = normalize(req.email());
        UUID userId = UUID.randomUUID();
        OffsetDateTime now = now();
        User user = new User(userId, email, encoder.encode(req.password()), now);
        try {
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            // The only constraint a new user can break is the unique email index.
            log.info("register rejected: email in use");
            throw new ApiException(HttpStatus.CONFLICT, "email_in_use", "That email already has an account.");
        }
        Session session = startSession(user, req.deviceId(), req.deviceName(), req.platform(), now);
        log.info("register succeeded");
        return session;
    }

    @Transactional
    Session login(LoginRequest req) {
        String email = normalize(req.email());
        OptionalLong locked = limiter.lockedFor(email);
        if (locked.isPresent()) {
            log.warn("login rejected: too many attempts");
            HttpHeaders headers = new HttpHeaders();
            headers.set(HttpHeaders.RETRY_AFTER, Long.toString(locked.getAsLong()));
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "too_many_attempts",
                    "Too many tries. Try again in a few minutes.", headers);
        }
        // BCrypt compares only the first 72 bytes, so a longer password would match the shorter one.
        if (req.password().getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            throw validation("Password must be at most 72 bytes.");
        }
        User user = users.findActiveByEmail(email).orElse(null);
        boolean ok = encoder.matches(req.password(), user != null ? user.getPasswordHash() : dummyHash) && user != null;
        if (!ok) {
            log.warn("login failed");
            limiter.recordFailure(email);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "invalid_credentials", "Email or password is wrong.");
        }
        limiter.reset(email);
        Session session = startSession(user, req.deviceId(), req.deviceName(), req.platform(), now());
        log.info("login succeeded");
        return session;
    }

    /** Swaps a live refresh token for a new one and a new access token. */
    @Transactional
    Session refresh(String refreshToken) {
        OffsetDateTime now = now();
        String hash = refreshToken == null ? null : TokenService.hash(refreshToken);
        RefreshToken owner = hash == null ? null : refreshTokens.findByTokenHash(hash).orElse(null);
        // The update decides: only one of two requests with the same token changes a row.
        if (owner != null && refreshTokens.revokeLive(hash, now) != 1) {
            owner = null;
        }
        User user = owner == null ? null : users.findByIdAndDeletedAtIsNull(owner.getUserId()).orElse(null);
        if (user == null) {
            log.warn("refresh rejected");
            throw new ApiException(HttpStatus.UNAUTHORIZED, "invalid_token", "Please log in again.");
        }
        devices.touch(owner.getDeviceId(), now);
        Session session = issue(user, owner.getDeviceId(), now);
        log.info("refresh succeeded");
        return session;
    }

    @Transactional
    void logout(String refreshToken) {
        if (refreshToken != null)
            refreshTokens.revoke(TokenService.hash(refreshToken), now());
        log.info("logout");
    }

    /**
     * Emails a one-time link when the email has an account. Says nothing either way,
     * so the answer can't be used to find accounts.
     */
    @Transactional
    void requestPasswordReset(PasswordResetRequest req) {
        User user = users.findActiveByEmail(normalize(req.email())).orElse(null);
        if (user == null) {
            log.info("password reset requested: no account");
            return;
        }
        String token = tokens.newRefreshToken();
        resetTokens.save(new PasswordResetToken(TokenService.hash(token), user.getId(),
                now().plus(props.auth().resetTtl())));
        try {
            mailer.send(user.getEmail(), token);
            log.info("password reset email sent");
        } catch (MailException e) {
            // The type only. The message can hold the address.
            log.warn("password reset email failed: {}", e.getClass().getName());
        }
    }

    /** Sets the new password with a link that works once, then logs out every device. */
    @Transactional
    void confirmPasswordReset(PasswordResetConfirmRequest req) {
        // Checked first, so a rejected password doesn't use up the link.
        if (req.newPassword().isBlank()) {
            throw validation("Enter a password.");
        }
        if (req.newPassword().getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            throw validation("Password must be at most 72 bytes.");
        }
        OffsetDateTime now = now();
        String hash = TokenService.hash(req.token().trim());
        PasswordResetToken token = resetTokens.findByTokenHash(hash).orElse(null);
        // The update decides: only one of two requests with the same link changes a row.
        if (token == null || resetTokens.use(hash, now) != 1
                || users.updatePasswordHash(token.getUserId(), encoder.encode(req.newPassword())) != 1) {
            log.warn("password reset rejected");
            // The exception rolls back, so a link for a deleted account isn't used up.
            throw new ApiException(HttpStatus.GONE, "invalid_token", "This reset link has expired or was already used.");
        }
        resetTokens.useAllForUser(token.getUserId(), now);
        refreshTokens.revokeAllForUser(token.getUserId(), now);
        log.info("password reset succeeded");
    }

    private Session startSession(User user, UUID deviceId, String deviceName, String platform, OffsetDateTime now) {
        if (devices.register(deviceId, user.getId(), deviceName.trim(), platform, now) != 1) {
            log.warn("device rejected: owned by another account");
            // Rolls back a registration too, so no account is left behind by a bad request.
            throw validation("This device is already used by another account.");
        }
        return issue(user, deviceId, now);
    }

    private Session issue(User user, UUID deviceId, OffsetDateTime now) {
        // One live refresh token per device, so a new login ends the previous one.
        refreshTokens.revokeLiveForDevice(deviceId, now);
        String refreshToken = tokens.newRefreshToken();
        refreshTokens.save(new RefreshToken(user.getId(), deviceId, TokenService.hash(refreshToken),
                now.plus(props.auth().refreshTtl())));
        var body = new AuthResponse(tokens.newAccessToken(user.getId()), tokens.accessTtlSeconds(),
                new UserDto(user.getId(), user.getEmail()));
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
