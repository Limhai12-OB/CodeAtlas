package dev.codeatlas.ingestion.api;

import dev.codeatlas.shared.error.ApiException;
import org.springframework.http.HttpStatus;

/**
 * Expected ingestion failure (bad URL, repository not found, rejected archive, limit exceeded...).
 * The message is shown to the user, both as an HTTP 400 problem (when raised by a request) and as
 * the failure reason of an analysis, so it must be clear and must not leak server internals.
 */
public class IngestionException extends ApiException {

    private final String code;

    public IngestionException(String code, String message) {
        super(HttpStatus.BAD_REQUEST, code, message);
        this.code = code;
    }

    public IngestionException(String code, String message, Throwable cause) {
        this(code, message);
        initCause(cause);
    }

    /** Stable machine-readable reason, e.g. {@code github-not-found}, {@code archive-unsafe}. */
    public String code() {
        return code;
    }
}
