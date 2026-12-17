package com.tracepad.common;

import java.util.Comparator;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import lombok.extern.slf4j.Slf4j;

/**
 * Turns every failure into a {@link ProblemDetail}. The framework's own
 * wording is replaced with a fixed sentence, so a body never carries an
 * exception class, SQL, an email or an id.
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final String NOT_VALID = "The request is not valid.";
    private static final String FAILED = "Something went wrong.";

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ProblemDetail> api(ApiException e) {
        return ResponseEntity.status(e.status()).headers(e.headers())
                .body(Problems.of(e.status(), e.code(), e.getMessage()));
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException e,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        // Sorted so the same bad request always gets the same message.
        String message = e.getBindingResult().getFieldErrors().stream()
                .sorted(Comparator.comparing(f -> f.getField()))
                .map(f -> f.getDefaultMessage())
                .findFirst()
                .orElse(NOT_VALID);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Problems.of(HttpStatus.BAD_REQUEST, "validation_failed", message));
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException e,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Problems.of(HttpStatus.BAD_REQUEST, "validation_failed", NOT_VALID));
    }

    /** Every other framework error (wrong method, missing parameter, ...). */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception e, Object body, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        HttpStatus http = HttpStatus.valueOf(status.value());
        boolean client = status.is4xxClientError();
        ProblemDetail problem = Problems.of(http, client && http == HttpStatus.BAD_REQUEST ? "validation_failed" : null,
                client ? NOT_VALID : FAILED);
        return ResponseEntity.status(status).headers(headers).body(problem);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> unexpected(Exception e) {
        // The type only. The message or cause could hold a secret or an id.
        log.error("unexpected failure: {}", e.getClass().getName());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Problems.of(HttpStatus.INTERNAL_SERVER_ERROR, null, FAILED));
    }
}
