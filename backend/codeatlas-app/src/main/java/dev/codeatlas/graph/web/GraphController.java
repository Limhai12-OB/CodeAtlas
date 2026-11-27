package dev.codeatlas.graph.web;

import dev.codeatlas.graph.api.GraphQueryService;
import dev.codeatlas.graph.api.GraphQueryService.Direction;
import dev.codeatlas.graph.api.GraphViews.FileContent;
import dev.codeatlas.graph.api.GraphViews.FileEntry;
import dev.codeatlas.graph.api.GraphViews.GraphView;
import dev.codeatlas.graph.api.GraphViews.ViewRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import dev.codeatlas.graph.api.GraphViews.NodeDetail;
import dev.codeatlas.graph.api.GraphViews.NodeSummary;
import dev.codeatlas.graph.api.GraphViews.RelationPage;
import dev.codeatlas.graph.api.SnapshotAccess;
import dev.codeatlas.identity.api.AuthenticatedUser;
import dev.codeatlas.shared.error.ApiException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Read access to a snapshot's persisted code graph and sources. Every request is ownership-checked first. */
@RestController
@RequestMapping("/api/v1/snapshots/{snapshotId}")
class GraphController {

    private static final int MAX_PAGE_SIZE = 200;
    private static final int MAX_SEARCH_RESULTS = 50;

    private final SnapshotAccess access;
    private final GraphQueryService graph;

    GraphController(SnapshotAccess access, GraphQueryService graph) {
        this.access = access;
        this.graph = graph;
    }

    /**
     * Explorer projection: visible nodes for the given expanded set and filters, with relationships
     * merged onto the nearest visible node. POST because the expanded set can be large.
     */
    @PostMapping("/graph/view")
    GraphView view(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId,
            @Valid @RequestBody ViewRequest request) {
        access.requireReadable(user.id(), snapshotId);
        return graph.view(snapshotId, request);
    }

    /** Containment tree: root modules, or the children of {@code parentId}. */
    @GetMapping("/tree")
    List<NodeSummary> tree(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId,
            @RequestParam(required = false) Long parentId) {
        access.requireReadable(user.id(), snapshotId);
        return graph.children(snapshotId, parentId);
    }

    @GetMapping("/nodes/{nodeId}")
    NodeDetail node(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId,
            @PathVariable long nodeId) {
        access.requireReadable(user.id(), snapshotId);
        return graph.node(snapshotId, nodeId);
    }

    /** Looks a node up by its stable key (e.g. {@code type:com.acme.OrderService}). */
    @GetMapping("/nodes/by-key")
    NodeSummary nodeByKey(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId,
            @RequestParam String key) {
        access.requireReadable(user.id(), snapshotId);
        return graph.nodeByKey(snapshotId, key);
    }

    @GetMapping("/nodes/{nodeId}/relations")
    RelationPage relations(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId,
            @PathVariable long nodeId,
            @RequestParam(defaultValue = "out") String direction,
            @RequestParam(required = false) String kinds,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        access.requireReadable(user.id(), snapshotId);
        Direction dir = switch (direction.toLowerCase(Locale.ROOT)) {
            case "out" -> Direction.OUT;
            case "in" -> Direction.IN;
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "invalid-direction", "direction must be 'out' or 'in'");
        };
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid-page", "page must be ≥ 0 and size 1–" + MAX_PAGE_SIZE);
        }
        return graph.relations(snapshotId, nodeId, dir, csv(kinds), page, size);
    }

    @GetMapping("/search")
    List<NodeSummary> search(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId,
            @RequestParam String q,
            @RequestParam(required = false) String kinds,
            @RequestParam(defaultValue = "false") boolean includeExternal,
            @RequestParam(defaultValue = "20") int limit) {
        access.requireReadable(user.id(), snapshotId);
        if (q.isBlank() || q.length() > 200) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid-query", "Search text must be 1–200 characters");
        }
        return graph.search(snapshotId, q, csv(kinds), includeExternal, Math.min(Math.max(limit, 1), MAX_SEARCH_RESULTS));
    }

    /** Directory listing of stored sources: sub-directories first, then files. */
    @GetMapping("/files")
    List<FileEntry> files(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId,
            @RequestParam(required = false) String dir) {
        access.requireReadable(user.id(), snapshotId);
        return graph.files(snapshotId, dir);
    }

    /** Lines {@code from}–{@code to} (1-based, inclusive) of a stored file. Paths are matched exactly, never on disk. */
    @GetMapping("/files/content")
    FileContent content(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId,
            @RequestParam String path,
            @RequestParam(required = false) Integer from,
            @RequestParam(required = false) Integer to) {
        access.requireReadable(user.id(), snapshotId);
        return graph.content(snapshotId, path, from, to);
    }

    private static Set<String> csv(String value) {
        if (value == null || value.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(value.split(",")).map(String::trim).filter(s -> !s.isEmpty())
                .map(s -> s.toUpperCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
    }
}
