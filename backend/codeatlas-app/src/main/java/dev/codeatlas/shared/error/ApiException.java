package dev.codeatlas.shared.error;

import java.net.URI;
import org.springframework.http.HttpStatus;

/**
 * Base class for expected, client-facing errors. Rendered as RFC 9457 problem details by
 * {@link ApiExceptionHandler}. The message is shown to the user, so it must not leak internals.
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final URI type;

    public ApiException(HttpStatus status, String problemCode, String message) {
        super(message);
        this.status = status;
        this.type = URI.create("urn:codeatlas:problem:" + problemCode);
    }

    public HttpStatus status() {
        return status;
    }

    public URI type() {
        return type;
    }

    public static ApiException notFound(String what) {
        return new ApiException(HttpStatus.NOT_FOUND, "not-found", what + " not found");
    }

    public static ApiException badRequest(String problemCode, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, problemCode, message);
    }
}
