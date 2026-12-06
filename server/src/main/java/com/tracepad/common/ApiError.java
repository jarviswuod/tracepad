package com.tracepad.common;

/**
 * The error body every endpoint returns: a stable code and text that can be
 * shown to the user.
 */
public record ApiError(String code, String message) {
}
