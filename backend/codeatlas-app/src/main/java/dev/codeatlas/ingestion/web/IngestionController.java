package dev.codeatlas.ingestion.web;

import dev.codeatlas.ingestion.api.LocalSourcePolicy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.unit.DataSize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/ingestion")
class IngestionController {

    private final LocalSourcePolicy localPolicy;
    private final long maxArchiveBytes;

    IngestionController(LocalSourcePolicy localPolicy,
            @Value("${codeatlas.ingestion.max-archive-bytes}") DataSize maxArchiveBytes) {
        this.localPolicy = localPolicy;
        this.maxArchiveBytes = maxArchiveBytes.toBytes();
    }

    /** What the import dialog can offer on this server. */
    record Capabilities(boolean localImportEnabled, long maxArchiveBytes, boolean privateGitHubRepositories) {
    }

    @GetMapping("/capabilities")
    Capabilities capabilities() {
        return new Capabilities(localPolicy.enabled(), maxArchiveBytes, false);
    }
}
