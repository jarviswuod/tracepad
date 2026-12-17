package com.tracepad.common;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/**
 * Builds the one error body every endpoint returns. {@code detail} is the
 * sentence the user sees and {@code code} is the stable machine-readable
 * code. Neither may carry an exception class, SQL, an email or an id.
 */
public final class Problems {

    private Problems() {
    }

    public static ProblemDetail of(HttpStatus status, String code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        if (code != null) {
            problem.setProperty("code", code);
        }
        return problem;
    }
}
