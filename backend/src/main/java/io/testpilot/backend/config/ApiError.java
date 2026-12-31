package io.testpilot.backend.config;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Shortcuts for error responses with a clear message. */
public final class ApiError {

    private ApiError() {
    }

    public static ResponseStatusException notFound(String what) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, what + " not found");
    }

    public static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    public static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
