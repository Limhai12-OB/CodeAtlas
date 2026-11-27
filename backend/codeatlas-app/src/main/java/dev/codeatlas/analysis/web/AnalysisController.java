package dev.codeatlas.analysis.web;

import dev.codeatlas.analysis.api.AnalysisService;
import dev.codeatlas.analysis.api.SnapshotDetail;
import dev.codeatlas.analysis.api.SnapshotView;
import dev.codeatlas.analysis.api.StartedAnalysis;
import dev.codeatlas.identity.api.AuthenticatedUser;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/v1")
class AnalysisController {

    private final AnalysisService analyses;
    private final SnapshotEventBroadcaster events;

    AnalysisController(AnalysisService analyses, SnapshotEventBroadcaster events) {
        this.analyses = analyses;
        this.events = events;
    }

    record StartAnalysisRequest(@Size(max = 200) String ref) {
    }

    /** Queues an analysis of a GITHUB or LOCAL project ({@code ref} overrides the default branch). */
    @PostMapping("/projects/{projectId}/analyses")
    @ResponseStatus(HttpStatus.ACCEPTED)
    StartedAnalysis start(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID projectId,
            @Valid @RequestBody(required = false) StartAnalysisRequest body) {
        return analyses.start(user.id(), projectId, body == null ? null : body.ref());
    }

    /** Uploads a new archive for an existing ZIP project and queues its analysis. */
    @PostMapping(path = "/projects/{projectId}/analyses/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    StartedAnalysis upload(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID projectId,
            @RequestPart("archive") MultipartFile archive) throws IOException {
        try (InputStream in = archive.getInputStream()) {
            return analyses.startWithUpload(user.id(), projectId, in, archive.getOriginalFilename());
        }
    }

    @GetMapping("/projects/{projectId}/analyses")
    List<SnapshotView> history(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID projectId) {
        return analyses.list(user.id(), projectId);
    }

    @GetMapping("/snapshots/{snapshotId}")
    SnapshotDetail get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId) {
        return analyses.get(user.id(), snapshotId);
    }

    @PostMapping("/snapshots/{snapshotId}/cancel")
    @ResponseStatus(HttpStatus.ACCEPTED)
    SnapshotView cancel(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId) {
        return analyses.cancel(user.id(), snapshotId);
    }

    /**
     * Server-Sent Events: a {@code snapshot} event carrying a {@link SnapshotView} immediately and on
     * every change; the stream completes after the terminal state is sent.
     */
    @GetMapping(path = "/snapshots/{snapshotId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @ApiResponse(responseCode = "200", content = @Content(mediaType = MediaType.TEXT_EVENT_STREAM_VALUE,
            schema = @Schema(implementation = SnapshotView.class)))
    SseEmitter events(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId) {
        return events.subscribe(analyses.requireOwned(user.id(), snapshotId));
    }
}
