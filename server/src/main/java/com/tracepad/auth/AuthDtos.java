package com.tracepad.auth;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Request and response bodies of /auth, matching contract/openapi.yaml. */
final class AuthDtos {
        private AuthDtos() {
        }

        static final String EMAIL_PATTERN = "^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$";

        record RegisterRequest(
                        @NotBlank(message = "Enter an email address.") @Size(max = 254, message = "That email is too long.") @Pattern(regexp = EMAIL_PATTERN, message = "Enter a valid email address.") String email,
                        @NotNull(message = "Enter a password.") @Size(min = 8, message = "Password must be at least 8 characters.") String password,
                        @NotNull(message = "Device id is required.") @JsonProperty("device_id") UUID deviceId,
                        @NotBlank(message = "Device name is required.") @Size(max = 100, message = "Device name is too long.") @JsonProperty("device_name") String deviceName,
                        @NotNull(message = "Platform is required.") @Pattern(regexp = "web|android", message = "Platform must be web or android.") String platform) {
                public RegisterRequest {
                        email = AuthDtos.trim(email);
                        deviceName = AuthDtos.trim(deviceName);
                }
        }

        record LoginRequest(
                        @NotBlank(message = "Enter an email address.") @Size(max = 254, message = "That email is too long.") String email,
                        @NotBlank(message = "Enter a password.") String password,
                        @NotNull(message = "Device id is required.") @JsonProperty("device_id") UUID deviceId,
                        @NotBlank(message = "Device name is required.") @Size(max = 100, message = "Device name is too long.") @JsonProperty("device_name") String deviceName,
                        @NotNull(message = "Platform is required.") @Pattern(regexp = "web|android", message = "Platform must be web or android.") String platform) {
                public LoginRequest {
                        email = AuthDtos.trim(email);
                        deviceName = AuthDtos.trim(deviceName);
                }
        }

        record PasswordResetRequest(
                        @NotBlank(message = "Enter an email address.") @Size(max = 254, message = "That email is too long.") @Pattern(regexp = EMAIL_PATTERN, message = "Enter a valid email address.") String email) {
                public PasswordResetRequest {
                        email = AuthDtos.trim(email);
                }
        }

        record PasswordResetConfirmRequest(
                        @NotBlank(message = "The reset link is not complete.") String token,
                        @NotNull(message = "Enter a password.") @Size(min = 8, message = "Password must be at least 8 characters.") @JsonProperty("new_password") String newPassword) {
        }

        /**
         * Validation then sees the value the service stores. Null stays null
         * so @NotNull can report it.
         */
        private static String trim(String value) {
                return value == null ? null : value.trim();
        }

        record UserDto(UUID id, String email) {
        }

        record AuthResponse(
                        @JsonProperty("access_token") String accessToken,
                        @JsonProperty("expires_in") long expiresIn,
                        UserDto user) {
        }

        /**
         * What the service hands the controller: the body plus the refresh token for
         * the cookie.
         */
        record Session(AuthResponse body, String refreshToken) {
        }
}
