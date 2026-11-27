package dev.codeatlas.engine.model;

/**
 * Something the engine could not analyse. Diagnostics feed the snapshot's limitations; they are never
 * turned into guessed relationships.
 *
 * @param subject the unresolved name, when applicable (e.g. {@code Foo} or {@code repo.findAll})
 */
public record Diagnostic(Category category, String filePath, int line, String message, String subject) {

    public enum Category {
        PARSE_ERROR, UNRESOLVED_TYPE, UNRESOLVED_CALL, DUPLICATE_TYPE, SKIPPED_FILE,
        /** A request-mapping path that is not a compile-time constant. */
        DYNAMIC_PATH,
        /** Two handlers map the same HTTP method and path. */
        DUPLICATE_ENDPOINT
    }
}
