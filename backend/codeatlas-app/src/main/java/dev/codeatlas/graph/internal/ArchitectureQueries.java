package dev.codeatlas.graph.internal;

import dev.codeatlas.engine.model.EdgeKind;
import dev.codeatlas.graph.api.ArchitectureService;
import dev.codeatlas.graph.api.ArchitectureViews.DependencyCell;
import dev.codeatlas.graph.api.ArchitectureViews.DependencyCycle;
import dev.codeatlas.graph.api.ArchitectureViews.DependencyEvidence;
import dev.codeatlas.graph.api.ArchitectureViews.DependencyEvidencePage;
import dev.codeatlas.graph.api.ArchitectureViews.DependencyLevel;
import dev.codeatlas.graph.api.ArchitectureViews.DependencyUnit;
import dev.codeatlas.graph.api.ArchitectureViews.DependencyView;
import dev.codeatlas.graph.api.ArchitectureViews.EndpointView;
import dev.codeatlas.graph.api.ArchitectureViews.FlowEdge;
import dev.codeatlas.graph.api.ArchitectureViews.FlowNode;
import dev.codeatlas.graph.api.ArchitectureViews.FlowView;
import dev.codeatlas.graph.api.ArchitectureViews.RequestShape;
import dev.codeatlas.graph.api.GraphViews.EvidenceView;
import dev.codeatlas.graph.api.GraphViews.NodeRef;
import dev.codeatlas.graph.api.GraphViews.NodeSummary;
import dev.codeatlas.shared.error.ApiException;
import dev.codeatlas.shared.graph.StronglyConnected;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Endpoints, request flows and dependency structure (decision #42). Traversals run on the cached
 * {@link SnapshotGraph}; SQL is used only for data the in-memory graph does not hold (metadata, evidence).
 */
@Service
@Transactional(readOnly = true)
class ArchitectureQueries implements ArchitectureService {

    static final int MAX_FLOW_NODES = 80;
    static final int MAX_DEPENDENCY_UNITS = 400;

    private static final boolean[] DEPENDENCY_KINDS = new boolean[SnapshotGraph.EDGE_KINDS.size()];
    private static final int CALLS = EdgeKind.CALLS.ordinal();
    private static final int EXTENDS = EdgeKind.EXTENDS.ordinal();
    private static final int IMPLEMENTS = EdgeKind.IMPLEMENTS.ordinal();
    private static final int REFERENCES = EdgeKind.REFERENCES.ordinal();
    private static final int MAPS_TO = EdgeKind.MAPS_TO.ordinal();
    private static final int INFERRED = SnapshotGraph.RESOLUTIONS.indexOf("INFERRED");

    static {
        for (EdgeKind k : EdgeKind.values()) {
            DEPENDENCY_KINDS[k.ordinal()] = k.isDependency();
        }
    }

    private final JdbcClient jdbc;
    private final SnapshotGraphCache graphs;
    private final ObjectMapper json;

    ArchitectureQueries(JdbcClient jdbc, SnapshotGraphCache graphs, ObjectMapper json) {
        this.jdbc = jdbc;
        this.graphs = graphs;
        this.json = json;
    }

    // ================================================================== endpoints

    private static final String ENDPOINTS = "SELECT " + JdbcGraphQueries.SUMMARY_COLUMNS
            + ", ep.id AS ep_id, (ep.metadata->'attributes')::text AS ep_attrs,"
            + " c.id AS c_id, c.node_key AS c_key, c.kind AS c_kind, c.name AS c_name"
            + " FROM code_nodes ep"
            + " JOIN code_edges x ON x.snapshot_id = ep.snapshot_id AND x.target_id = ep.id AND x.kind = 'EXPOSES'"
            + " JOIN code_nodes n ON n.id = x.source_id AND n.snapshot_id = ep.snapshot_id"
            + " JOIN code_nodes c ON c.id = n.parent_id AND c.snapshot_id = ep.snapshot_id"
            + " LEFT JOIN source_files f ON f.id = n.file_id"
            + " WHERE ep.snapshot_id = :s AND ep.kind = 'ENDPOINT'";

    @Override
    public List<EndpointView> endpoints(UUID snapshotId) {
        return jdbc.sql(ENDPOINTS + " ORDER BY ep.metadata->'attributes'->>'path' COLLATE \"C\", ep.metadata->'attributes'->>'httpMethod', ep.id")
                .param("s", snapshotId)
                .query(this::endpoint).list();
    }

    private EndpointView endpointById(UUID snapshotId, long endpointId) {
        return jdbc.sql(ENDPOINTS + " AND ep.id = :id")
                .param("s", snapshotId).param("id", endpointId)
                .query(this::endpoint).optional().orElseThrow(() -> ApiException.notFound("Endpoint"));
    }

    private EndpointView endpoint(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        JsonNode attrs = json.readTree(rs.getString("ep_attrs"));
        return new EndpointView(rs.getLong("ep_id"), attrs.path("httpMethod").asString(), attrs.path("path").asString(),
                attrs.path("dynamicPath").asBoolean(false) || "true".equals(attrs.path("dynamicPath").asString()),
                text(attrs, "consumes"), text(attrs, "produces"), JdbcGraphQueries.summary(rs, i),
                new NodeRef(rs.getLong("c_id"), rs.getString("c_key"), rs.getString("c_kind"), rs.getString("c_name")));
    }

    private static String text(JsonNode attrs, String name) {
        JsonNode v = attrs.path(name);
        return v.isMissingNode() || v.isNull() ? null : v.asString();
    }

    // ================================================================== request shape

    private static final String TYPE_BY_NAME = "SELECT id, node_key, kind, name FROM code_nodes"
            + " WHERE snapshot_id = :s AND qualified_name = :q AND kind IN ('CLASS', 'RECORD', 'ENUM', 'INTERFACE')"
            + " ORDER BY test, id LIMIT 1";

    @Override
    public RequestShape request(UUID snapshotId, long endpointId) {
        EndpointView endpoint = endpointById(snapshotId, endpointId);
        String parameters = jdbc.sql("SELECT coalesce(metadata->'parameters', '[]'::jsonb)::text FROM code_nodes"
                        + " WHERE snapshot_id = :s AND id = :id")
                .param("s", snapshotId).param("id", endpoint.handler().id())
                .query(String.class).single();
        List<RequestShapes.Param> params = new ArrayList<>();
        json.readTree(parameters).forEach(p -> params.add(new RequestShapes.Param(p.path("name").asString(),
                p.path("type").asString(), p.path("resolvedType").asString(), annotations(p.path("annotations")))));
        Map<String, Optional<RequestShapes.TypeInfo>> types = new HashMap<>();
        return RequestShapes.build(endpoint, params, q -> types.computeIfAbsent(q, k -> type(snapshotId, k)));
    }

    private Optional<RequestShapes.TypeInfo> type(UUID snapshotId, String qualifiedName) {
        Optional<NodeRef> ref = jdbc.sql(TYPE_BY_NAME).param("s", snapshotId).param("q", qualifiedName)
                .query((rs, i) -> new NodeRef(rs.getLong("id"), rs.getString("node_key"), rs.getString("kind"), rs.getString("name")))
                .optional();
        return ref.map(r -> {
            List<RequestShapes.Field> fields = jdbc.sql("SELECT name, metadata::text AS metadata FROM code_nodes"
                            + " WHERE snapshot_id = :s AND parent_id = :id AND kind = 'FIELD' ORDER BY start_line NULLS LAST, id")
                    .param("s", snapshotId).param("id", r.id())
                    .query((rs, i) -> {
                        JsonNode m = json.readTree(rs.getString("metadata"));
                        Set<String> modifiers = new HashSet<>();
                        m.path("modifiers").forEach(x -> modifiers.add(x.asString()));
                        String type = m.path("attributes").path("fieldType").asString("");
                        return new RequestShapes.Field(rs.getString("name"), type.isEmpty() ? "Object" : type, modifiers,
                                annotations(m.path("annotations")));
                    }).list();
            String superclass = jdbc.sql("SELECT t.qualified_name FROM code_edges e"
                            + " JOIN code_nodes t ON t.id = e.target_id AND t.snapshot_id = e.snapshot_id"
                            + " WHERE e.snapshot_id = :s AND e.source_id = :id AND e.kind = 'EXTENDS' ORDER BY t.id LIMIT 1")
                    .param("s", snapshotId).param("id", r.id())
                    .query(String.class).optional().orElse(null);
            return new RequestShapes.TypeInfo(r, fields, superclass);
        });
    }

    private static List<RequestShapes.Annotation> annotations(JsonNode list) {
        List<RequestShapes.Annotation> result = new ArrayList<>();
        list.forEach(a -> {
            Map<String, String> attributes = new LinkedHashMap<>();
            a.path("attributes").properties().forEach(e -> attributes.put(e.getKey(), e.getValue().asString()));
            result.add(new RequestShapes.Annotation(a.path("name").asString(), a.path("qualifiedName").asString(), attributes));
        });
        return result;
    }

    // ================================================================== flow

    @Override
    public FlowView flow(UUID snapshotId, long endpointId, int maxSteps) {
        EndpointView endpoint = endpointById(snapshotId, endpointId);
        SnapshotGraph g = graphs.get(snapshotId);
        Integer epIndex = g.indexById.get(endpointId);
        Integer handler = g.indexById.get(endpoint.handler().id());
        if (epIndex == null || handler == null) {
            throw ApiException.notFound("Endpoint");
        }
        return new FlowBuilder(g, maxSteps).build(endpoint, handler);
    }

    /** Breadth-first walk over method calls; results are rolled up to types. */
    private static final class FlowBuilder {

        private final SnapshotGraph g;
        private final int maxSteps;
        private final Map<Integer, Integer> stepOf = new LinkedHashMap<>();
        private final Map<String, TreeSet<String>> edgeMethods = new TreeMap<>();
        private final Map<String, Boolean> edgeInferred = new HashMap<>();
        private final Map<Integer, List<Integer>> subtypes = new HashMap<>();
        private boolean truncated;

        FlowBuilder(SnapshotGraph g, int maxSteps) {
            this.g = g;
            this.maxSteps = maxSteps;
        }

        FlowView build(EndpointView endpoint, int handler) {
            int controller = g.typeOf(handler);
            addNode(controller, 0);
            ArrayDeque<int[]> queue = new ArrayDeque<>(); // {method, step}
            boolean[] seen = new boolean[g.size];
            queue.add(new int[] {handler, 0});
            seen[handler] = true;
            while (!queue.isEmpty()) {
                int[] item = queue.poll();
                int method = item[0];
                int step = item[1];
                int from = g.typeOf(method);
                for (int e : g.out(method)) {
                    if (g.edgeKind[e] != CALLS) {
                        continue;
                    }
                    int target = g.edgeTarget[e];
                    if (g.kind[target] == SnapshotGraph.EXTERNAL) {
                        continue; // libraries are outside the application flow
                    }
                    int to = g.typeOf(target);
                    if (to < 0 || to == from) {
                        enqueueMember(queue, seen, target, step); // calls within a type continue the walk
                        continue;
                    }
                    if (step + 1 > maxSteps || !addNode(to, step + 1)) {
                        truncated = true;
                        continue;
                    }
                    String called = g.kind[target] == SnapshotGraph.METHOD || g.kind[target] == SnapshotGraph.CONSTRUCTOR
                            ? g.names[target] : null;
                    addEdge(from, to, "CALLS", called, g.edgeResolution[e] == INFERRED);
                    enqueueMember(queue, seen, target, step + 1);
                    dispatch(queue, seen, target, to, step + 1);
                }
            }
            addPersistence();
            return result(endpoint);
        }

        private void enqueueMember(ArrayDeque<int[]> queue, boolean[] seen, int member, int step) {
            if ((g.kind[member] == SnapshotGraph.METHOD || g.kind[member] == SnapshotGraph.CONSTRUCTOR) && !seen[member]) {
                seen[member] = true;
                queue.add(new int[] {member, step});
            }
        }

        /** A call to an interface/superclass method continues in each implementation of that method. */
        private void dispatch(ArrayDeque<int[]> queue, boolean[] seen, int method, int declaring, int step) {
            String signature = g.memberSignature(method);
            if (signature == null) {
                return;
            }
            for (int sub : subtypesOf(declaring)) {
                for (int member : g.children[sub]) {
                    if (signature.equals(g.memberSignature(member))) {
                        if (step + 1 > maxSteps || !addNode(sub, step + 1)) {
                            truncated = true;
                            continue;
                        }
                        addEdge(declaring, sub, "IMPLEMENTED_BY", null, true);
                        enqueueMember(queue, seen, member, step + 1);
                    }
                }
            }
        }

        /** Transitive subtypes (classes and interfaces extending or implementing {@code type}). */
        private List<Integer> subtypesOf(int type) {
            return subtypes.computeIfAbsent(type, t -> {
                List<Integer> result = new ArrayList<>();
                ArrayDeque<Integer> pending = new ArrayDeque<>(List.of(t));
                boolean[] visited = new boolean[g.size];
                visited[t] = true;
                while (!pending.isEmpty()) {
                    int current = pending.poll();
                    for (int e : g.in(current)) {
                        int k = g.edgeKind[e];
                        int sub = g.edgeSource[e];
                        if ((k == EXTENDS || k == IMPLEMENTS) && g.isType(sub) && !visited[sub]) {
                            visited[sub] = true;
                            result.add(sub);
                            pending.add(sub);
                        }
                    }
                }
                return result;
            });
        }

        /** Repositories reached → the entities they manage → the entities' tables. */
        private void addPersistence() {
            for (int type : List.copyOf(stepOf.keySet())) {
                if (!"REPOSITORY".equals(g.role[type])) {
                    continue;
                }
                for (int e : g.out(type)) {
                    int entity = g.edgeTarget[e];
                    if (g.edgeKind[e] == REFERENCES && "ENTITY".equals(g.role[entity])
                            && addNode(entity, stepOf.get(type) + 1)) {
                        addEdge(type, entity, "MANAGES", null, false);
                        for (int m : g.out(entity)) {
                            int table = g.edgeTarget[m];
                            if (g.edgeKind[m] == MAPS_TO && addNode(table, stepOf.get(entity) + 1)) {
                                addEdge(entity, table, "MAPS_TO", null, g.edgeResolution[m] == INFERRED);
                            }
                        }
                    }
                }
            }
        }

        /** @return whether the node is (now) part of the flow */
        private boolean addNode(int index, int step) {
            if (stepOf.containsKey(index)) {
                return true;
            }
            if (stepOf.size() >= MAX_FLOW_NODES) {
                return false;
            }
            stepOf.put(index, step);
            return true;
        }

        private void addEdge(int from, int to, String kind, String method, boolean inferred) {
            String id = from + ">" + to + ">" + kind;
            TreeSet<String> methods = edgeMethods.computeIfAbsent(id, k -> new TreeSet<>());
            if (method != null) {
                methods.add(method);
            }
            edgeInferred.merge(id, inferred, Boolean::logicalAnd); // inferred only if every call is
        }

        private FlowView result(EndpointView endpoint) {
            List<FlowNode> nodes = stepOf.entrySet().stream()
                    .map(e -> {
                        int i = e.getKey();
                        return new FlowNode(g.ids[i], g.keys[i], SnapshotGraph.NODE_KINDS.get(g.kind[i]), g.names[i],
                                g.qualifiedNames[i], g.role[i], g.layer[i], e.getValue());
                    })
                    .sorted(Comparator.comparingInt(FlowNode::step).thenComparing(FlowNode::name))
                    .toList();
            List<FlowEdge> edges = new ArrayList<>();
            edgeMethods.forEach((id, methods) -> {
                String[] parts = id.split(">");
                edges.add(new FlowEdge(g.ids[Integer.parseInt(parts[0])], g.ids[Integer.parseInt(parts[1])], parts[2],
                        List.copyOf(methods), edgeInferred.get(id)));
            });
            return new FlowView(endpoint, nodes, edges, truncated);
        }
    }

    // ================================================================== dependencies

    @Override
    public DependencyView dependencies(UUID snapshotId, DependencyLevel level, Long scopeId, boolean includeTests) {
        long start = System.nanoTime();
        SnapshotGraph g = graphs.get(snapshotId);
        int scope = -1;
        if (scopeId != null) {
            Integer s = g.indexById.get(scopeId);
            if (s == null || (g.kind[s] != SnapshotGraph.MODULE && g.kind[s] != SnapshotGraph.PACKAGE)) {
                throw ApiException.badRequest("invalid-scope", "Scope must be a module or package of this snapshot");
            }
            scope = s;
        }
        int[] unit = units(g, level, scope, includeTests);
        return new DependencyAnalysis(g, unit, level).run(start);
    }

    /** Unit index of each node at the given level, or -1 when the node is outside the analysis. */
    static int[] units(SnapshotGraph g, DependencyLevel level, int scope, boolean includeTests) {
        int[] unit = new int[g.size];
        Arrays.fill(unit, -1);
        int count = 0;
        boolean[] isUnit = new boolean[g.size];
        for (int i = 0; i < g.size; i++) {
            if (g.kind[i] >= SnapshotGraph.EXTERNAL || g.parent[i] < 0 && g.kind[i] != SnapshotGraph.MODULE) {
                continue; // libraries, endpoints and tables are not code units
            }
            if (!includeTests && g.testOnly[i]) {
                continue;
            }
            if (scope >= 0 && !g.isAncestor(scope, i)) {
                continue;
            }
            int u = switch (level) {
                case MODULE -> g.ancestorOfKind(i, SnapshotGraph.MODULE);
                case PACKAGE -> g.ancestorOfKind(i, SnapshotGraph.PACKAGE);
                case TYPE -> outermostType(g, i);
            };
            if (u >= 0 && (includeTests || !g.testOnly[u])) {
                unit[i] = u;
                if (!isUnit[u]) {
                    isUnit[u] = true;
                    count++;
                }
            }
        }
        if (count > MAX_DEPENDENCY_UNITS) {
            throw ApiException.badRequest("too-many-units", "This level has " + count + " units; at most "
                    + MAX_DEPENDENCY_UNITS + " can be shown. Choose a module or package as the scope.");
        }
        return unit;
    }

    private static int outermostType(SnapshotGraph g, int i) {
        int t = g.typeOf(i);
        while (t >= 0 && g.parent[t] >= 0 && g.isType(g.parent[t])) {
            t = g.parent[t];
        }
        return t;
    }

    /** Unit graph, Tarjan SCCs, metrics. */
    private static final class DependencyAnalysis {

        private final SnapshotGraph g;
        private final int[] unitOf;
        private final DependencyLevel level;

        DependencyAnalysis(SnapshotGraph g, int[] unitOf, DependencyLevel level) {
            this.g = g;
            this.unitOf = unitOf;
            this.level = level;
        }

        DependencyView run(long start) {
            // Dense unit numbering.
            Map<Integer, Integer> dense = new LinkedHashMap<>();
            for (int i : g.order) {
                if (unitOf[i] >= 0) {
                    dense.putIfAbsent(unitOf[i], dense.size());
                }
            }
            int n = dense.size();
            int[] nodeOf = new int[n];
            dense.forEach((node, d) -> nodeOf[d] = node);

            int[] types = new int[n];
            int[] abstractTypes = new int[n];
            for (int i = 0; i < g.size; i++) {
                if (unitOf[i] >= 0 && g.isType(i)) {
                    int d = dense.get(unitOf[i]);
                    types[d]++;
                    if (g.abstractType[i]) {
                        abstractTypes[d]++;
                    }
                }
            }

            Map<Long, int[]> cells = new TreeMap<>(); // {relationships, occurrences, perKind...}
            int kinds = SnapshotGraph.EDGE_KINDS.size();
            for (int e = 0; e < g.edgeSource.length; e++) {
                if (!DEPENDENCY_KINDS[g.edgeKind[e]]) {
                    continue;
                }
                int a = unitOf[g.edgeSource[e]];
                int b = unitOf[g.edgeTarget[e]];
                if (a < 0 || b < 0 || a == b) {
                    continue;
                }
                int da = dense.get(a);
                int db = dense.get(b);
                int[] cell = cells.computeIfAbsent(((long) da << 32) | db, k -> new int[2 + kinds]);
                cell[0]++;
                cell[1] += g.edgeOccurrences[e];
                cell[2 + g.edgeKind[e]]++;
            }
            List<List<Integer>> adjacency = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                adjacency.add(new ArrayList<>());
            }
            cells.keySet().forEach(k -> adjacency.get((int) (k >> 32)).add((int) (long) k));

            List<List<Integer>> sccs = StronglyConnected.components(n, adjacency);
            int[] component = new int[n];
            for (int c = 0; c < sccs.size(); c++) {
                for (int u : sccs.get(c)) {
                    component[u] = c;
                }
            }
            // Tarjan emits components dependencies-first; members of one component sorted by name.
            List<Integer> ordered = new ArrayList<>(n);
            List<DependencyCycle> cycles = new ArrayList<>();
            int[] cycleOf = new int[n];
            Arrays.fill(cycleOf, -1);
            for (List<Integer> scc : sccs) {
                List<Integer> members = scc.stream().sorted(Comparator.comparing(u -> g.qualifiedNames[nodeOf[u]] == null
                        ? g.names[nodeOf[u]] : g.qualifiedNames[nodeOf[u]])).toList();
                ordered.addAll(members);
                if (members.size() > 1) {
                    for (int u : members) {
                        cycleOf[u] = cycles.size();
                    }
                    List<Long> path = StronglyConnected.shortestCycle(members.getFirst(), adjacency, component).stream()
                            .map(u -> g.ids[nodeOf[u]]).toList();
                    cycles.add(new DependencyCycle(members.stream().map(u -> g.ids[nodeOf[u]]).toList(), path));
                }
            }

            int[] afferent = new int[n];
            int[] efferent = new int[n];
            cells.keySet().forEach(k -> {
                efferent[(int) (k >> 32)]++;
                afferent[(int) (long) k]++;
            });
            List<DependencyUnit> units = new ArrayList<>(n);
            for (int u : ordered) {
                int node = nodeOf[u];
                int ca = afferent[u];
                int ce = efferent[u];
                Double instability = ca + ce == 0 ? null : round((double) ce / (ca + ce));
                double abstractness = round(types[u] == 0 ? 0 : (double) abstractTypes[u] / types[u]);
                units.add(new DependencyUnit(g.ids[node], g.keys[node], SnapshotGraph.NODE_KINDS.get(g.kind[node]),
                        g.names[node], g.qualifiedNames[node], types[u], abstractTypes[u], ca, ce, instability,
                        abstractness, instability == null ? null : round(Math.abs(abstractness + instability - 1)),
                        cycleOf[u]));
            }
            List<DependencyCell> cellViews = new ArrayList<>(cells.size());
            cells.forEach((k, v) -> {
                int a = (int) (k >> 32);
                int b = (int) (long) k;
                Map<String, Integer> byKind = new LinkedHashMap<>();
                for (int kind = 0; kind < kinds; kind++) {
                    if (v[2 + kind] > 0) {
                        byKind.put(SnapshotGraph.EDGE_KINDS.get(kind), v[2 + kind]);
                    }
                }
                cellViews.add(new DependencyCell(g.ids[nodeOf[a]], g.ids[nodeOf[b]], v[0], v[1], byKind,
                        component[a] == component[b]));
            });
            return new DependencyView(level, units, cellViews, cycles, (System.nanoTime() - start) / 1000);
        }

        private static double round(double v) {
            return Math.round(v * 1000) / 1000.0;
        }
    }

    // ================================================================== evidence

    private static final String TWO_SUBTREES = """
            WITH RECURSIVE a AS (
                SELECT id, 0 AS level FROM code_nodes WHERE snapshot_id = :s AND id = :a
                UNION ALL
                SELECT c.id, a.level + 1 FROM code_nodes c JOIN a ON c.parent_id = a.id WHERE c.snapshot_id = :s AND a.level < 64),
            b AS (
                SELECT id, 0 AS level FROM code_nodes WHERE snapshot_id = :s AND id = :b
                UNION ALL
                SELECT c.id, b.level + 1 FROM code_nodes c JOIN b ON c.parent_id = b.id WHERE c.snapshot_id = :s AND b.level < 64)
            """;

    @Override
    public DependencyEvidencePage dependencyEvidence(UUID snapshotId, long sourceUnitId, long targetUnitId,
            boolean includeTests, int page, int size) {
        SnapshotGraph g = graphs.get(snapshotId);
        if (!g.indexById.containsKey(sourceUnitId) || !g.indexById.containsKey(targetUnitId)) {
            throw ApiException.notFound("Node");
        }
        String where = " FROM code_edges e JOIN code_nodes sn ON sn.id = e.source_id AND sn.snapshot_id = e.snapshot_id"
                + " JOIN code_nodes tn ON tn.id = e.target_id AND tn.snapshot_id = e.snapshot_id"
                + " WHERE e.snapshot_id = :s AND e.source_id IN (SELECT id FROM a) AND e.target_id IN (SELECT id FROM b)"
                + " AND e.kind NOT IN ('EXPOSES', 'MAPS_TO')" + (includeTests ? "" : " AND NOT sn.test AND NOT tn.test");
        long total = jdbc.sql(TWO_SUBTREES + "SELECT count(*)" + where)
                .param("s", snapshotId).param("a", sourceUnitId).param("b", targetUnitId)
                .query(Long.class).single();
        record Row(long source, long target, String kind, String resolution, int occurrences, String evidence) {
        }
        List<Row> rows = jdbc.sql(TWO_SUBTREES + "SELECT e.source_id, e.target_id, e.kind, e.resolution, e.occurrences,"
                        + " e.evidence::text AS evidence" + where
                        + " ORDER BY e.occurrences DESC, sn.qualified_name, tn.qualified_name, e.kind LIMIT :limit OFFSET :offset")
                .param("s", snapshotId).param("a", sourceUnitId).param("b", targetUnitId)
                .param("limit", size).param("offset", (long) page * size)
                .query((rs, i) -> new Row(rs.getLong("source_id"), rs.getLong("target_id"), rs.getString("kind"),
                        rs.getString("resolution"), rs.getInt("occurrences"), rs.getString("evidence")))
                .list();
        Map<Long, NodeSummary> summaries = new HashMap<>();
        if (!rows.isEmpty()) {
            TreeSet<Long> ids = new TreeSet<>();
            rows.forEach(r -> {
                ids.add(r.source());
                ids.add(r.target());
            });
            jdbc.sql("SELECT " + JdbcGraphQueries.SUMMARY_COLUMNS + JdbcGraphQueries.FROM_NODES
                            + " WHERE n.snapshot_id = :s AND n.id IN (:ids)")
                    .param("s", snapshotId).param("ids", ids)
                    .query(JdbcGraphQueries::summary).list()
                    .forEach(s -> summaries.put(s.id(), s));
        }
        List<DependencyEvidence> items = rows.stream().map(r -> {
            List<EvidenceView> evidence = new ArrayList<>();
            json.readTree(r.evidence()).forEach(ev -> evidence.add(
                    new EvidenceView(ev.path("file").asString(), ev.path("line").asInt(), ev.path("origin").asString())));
            return new DependencyEvidence(summaries.get(r.source()), summaries.get(r.target()), r.kind(), r.resolution(),
                    r.occurrences(), evidence);
        }).toList();
        return new DependencyEvidencePage(items, total, page, size);
    }
}
