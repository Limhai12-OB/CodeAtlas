package dev.codeatlas.analysis.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Live progress of the current stage.
 *
 * @param total {@code -1} when the total is not known yet (e.g. while walking a file tree)
 */
public record Progress(
        @Schema(nullable = true) String stage,
        long done,
        long total,
        @Schema(nullable = true) String message) {

    public static final Progress NONE = new Progress(null, 0, -1, null);
}
