package com.tracepad.common;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

/** Thrown by services to answer with a status and an {@link org.springframework.http.ProblemDetail}. */
public class ApiException extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    private final HttpHeaders headers;

    public ApiException(HttpStatus status, String code, String message) {
        this(status, code, message, new HttpHeaders());
    }

    public ApiException(HttpStatus status, String code, String message, HttpHeaders headers) {
        super(message);
        this.status = status;
        this.code = code;
        this.headers = headers;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public HttpHeaders headers() {
        return headers;
    }
}
