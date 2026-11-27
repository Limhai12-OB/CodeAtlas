package dev.codeatlas.graph.api;

import dev.codeatlas.graph.api.GraphViews.FileContent;
import dev.codeatlas.graph.api.GraphViews.FileEntry;
import dev.codeatlas.graph.api.GraphViews.GraphView;
import dev.codeatlas.graph.api.GraphViews.ViewRequest;
import dev.codeatlas.graph.api.GraphViews.NodeDetail;
import dev.codeatlas.graph.api.GraphViews.NodeSummary;
import dev.codeatlas.graph.api.GraphViews.RelationPage;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Reads the persisted graph. Callers must have authorised the snapshot via {@link SnapshotAccess};
 * every query is additionally scoped by snapshot id, so node ids from other snapshots are never visible.
 */
public interface GraphQueryService {

    enum Direction { OUT, IN }

    /** Hierarchical projection for the explorer canvas. */
    GraphView view(UUID snapshotId, ViewRequest request);

    /** Children of {@code parentId}, or the root modules when null. */
    List<NodeSummary> children(UUID snapshotId, Long parentId);

    NodeDetail node(UUID snapshotId, long nodeId);

    NodeSummary nodeByKey(UUID snapshotId, String key);

    RelationPage relations(UUID snapshotId, long nodeId, Direction direction, Set<String> kinds, int page, int size);

    List<NodeSummary> search(UUID snapshotId, String query, Set<String> kinds, boolean includeExternal, int limit);

    List<FileEntry> files(UUID snapshotId, String directory);

    FileContent content(UUID snapshotId, String path, Integer fromLine, Integer toLine);
}
