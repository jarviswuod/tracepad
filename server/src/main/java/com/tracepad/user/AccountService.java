package com.tracepad.user;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tracepad.auth.SessionRevoker;
import com.tracepad.common.ApiException;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
class AccountService {
    private static final int BCRYPT_MAX_BYTES = 72;

    private final UserRepository users;
    private final SessionRevoker sessions;
    private final PasswordEncoder encoder;
    private final Clock clock;

    AccountService(UserRepository users, SessionRevoker sessions, PasswordEncoder encoder, Clock clock) {
        this.users = users;
        this.sessions = sessions;
        this.encoder = encoder;
        this.clock = clock;
    }

    /** Soft delete: sets deleted_at and revokes every refresh token. No row is removed. */
    @Transactional
    void delete(UUID userId, String password) {
        User user = users.findByIdAndDeletedAtIsNull(userId).orElse(null);
        if (user == null) {
            log.warn("account delete rejected: account gone");
            throw new ApiException(HttpStatus.UNAUTHORIZED, "account_deleted", "This account was deleted. Please log out.");
        }
        // BCrypt reads only 72 bytes, so a longer text would match the shorter password.
        boolean ok = user.getPasswordHash() != null
                && password.getBytes(StandardCharsets.UTF_8).length <= BCRYPT_MAX_BYTES
                && encoder.matches(password, user.getPasswordHash());
        if (!ok) {
            log.warn("account delete rejected: wrong password");
            throw new ApiException(HttpStatus.FORBIDDEN, "wrong_password", "The password is wrong.");
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        users.softDelete(userId, now);
        sessions.revokeAll(userId, now);
        log.info("account deleted");
    }
}
