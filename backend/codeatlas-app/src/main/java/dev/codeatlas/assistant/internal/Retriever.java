package dev.codeatlas.assistant.internal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Hybrid retrieval (decision #56): explorer context, symbols named in the question, keyword search and,
 * when a semantic index exists, vector search; fused with reciprocal rank fusion. Works without AI.
 */
@Component
class Retriever {

    private static final Logger log = LoggerFactory.getLogger(Retriever.class);

    record Chunk(long id, Long nodeId, String header, String path, int startLine, int endLine, String content) {
    }

    record Hit(Chunk chunk, double score, Set<String> matchedBy) {
    }

    static final int PER_CHANNEL = 30;
    static final int RRF_K = 60;
    static final int MAX_CHUNK_CHARS = 3000;
    static final Map<String, Double> WEIGHTS = Map.of("context", 2.0, "symbol", 1.5, "semantic", 1.0, "lexical", 1.0);

    private static final Pattern TOKEN = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Set<String> STOPWORDS = Set.of("a", "an", "the", "is", "are", "was", "were", "be", "to", "of", "in",
            "on", "for", "and", "or", "it", "this", "that", "with", "as", "by", "at", "from", "how", "what", "where", "when",
            "which", "who", "why", "does", "do", "did", "can", "could", "should", "would", "i", "you", "me", "my", "we", "our",
            "there", "here", "about", "into", "than", "then", "so", "if", "not", "no", "yes", "all", "any", "some", "use",
            "used", "using", "code", "class", "method", "explain", "show", "tell", "please", "work", "works", "happen",
            "happens", "between", "each", "other");

    private static final String SELECT = """
            SELECT c.id, c.node_id, c.header, f.path, c.start_line, c.end_line, c.content
              FROM code_chunks c JOIN source_files f ON f.id = c.file_id
            """; // ends with a line break: callers append clauses

    private final JdbcClient jdbc;
    private final AiProvider provider;

    Retriever(JdbcClient jdbc, AiProvider provider) {
        this.jdbc = jdbc;
        this.provider = provider;
    }

    /**
     * @param semantic use vector search (only when the index was built with the provider's current model)
     */
    List<Hit> retrieve(UUID snapshotId, String question, List<Long> contextNodeIds, boolean semantic, int maxSources,
            int charBudget) {
        Map<String, List<Chunk>> channels = new LinkedHashMap<>();
        if (!contextNodeIds.isEmpty()) {
            channels.put("context", context(snapshotId, contextNodeIds));
        }
        List<String> symbols = symbols(question);
        if (!symbols.isEmpty()) {
            channels.put("symbol", bySymbol(snapshotId, symbols));
        }
        List<String> terms = terms(question);
        if (!terms.isEmpty()) {
            channels.put("lexical", lexical(snapshotId, terms));
        }
        if (semantic) {
            try {
                float[] q = provider.embed(List.of(question)).getFirst();
                channels.put("semantic", semantic(snapshotId, q, provider.embedModel()));
            } catch (AiProvider.AiException e) {
                log.info("Semantic retrieval skipped: {}", e.getMessage()); // keyword retrieval still answers
            }
        }
        boolean aboutTests = terms.stream().anyMatch(t -> t.startsWith("test"));
        boolean aboutDocs = terms.stream().anyMatch(t -> t.startsWith("doc") || t.equals("readme") || t.equals("guide"));
        return fuse(channels, maxSources, charBudget, aboutTests, aboutDocs);
    }

    /** Documentation sites (often in several languages) outrank code on word counts; rank them lower unless asked. */
    static final double DOC_FACTOR = 0.5;

    /** Test code is ranked lower unless the question is about tests: answers should describe the application. */
    static final double TEST_CODE_FACTOR = 0.5;

    static List<Hit> fuse(Map<String, List<Chunk>> channels, int maxSources, int charBudget) {
        return fuse(channels, maxSources, charBudget, true, true);
    }

    static List<Hit> fuse(Map<String, List<Chunk>> channels, int maxSources, int charBudget, boolean keepTests) {
        return fuse(channels, maxSources, charBudget, keepTests, true);
    }

    static List<Hit> fuse(Map<String, List<Chunk>> channels, int maxSources, int charBudget, boolean keepTests,
            boolean keepDocs) {
        Map<Long, Chunk> chunks = new HashMap<>();
        Map<Long, Double> scores = new HashMap<>();
        Map<Long, Set<String>> matched = new HashMap<>();
        channels.forEach((channel, list) -> {
            double weight = WEIGHTS.getOrDefault(channel, 1.0);
            for (int rank = 0; rank < list.size(); rank++) {
                Chunk c = list.get(rank);
                chunks.putIfAbsent(c.id(), c);
                double factor = (!keepTests && isTestPath(c.path()) ? TEST_CODE_FACTOR : 1.0)
                        * (!keepDocs && isDocumentation(c.path()) ? DOC_FACTOR : 1.0);
                scores.merge(c.id(), factor * weight / (RRF_K + rank + 1), Double::sum);
                matched.computeIfAbsent(c.id(), k -> new LinkedHashSet<>()).add(channel);
            }
        });
        List<Long> ranked = new ArrayList<>(scores.keySet());
        ranked.sort(Comparator.comparingDouble((Long id) -> -scores.get(id)).thenComparingLong(id -> id));
        List<Hit> hits = new ArrayList<>();
        int used = 0;
        for (long id : ranked) {
            Chunk c = chunks.get(id);
            int size = Math.min(c.content().length(), MAX_CHUNK_CHARS);
            if (hits.size() >= maxSources || (used + size > charBudget && !hits.isEmpty())) {
                continue; // a smaller later chunk may still fit
            }
            used += size;
            hits.add(new Hit(c, scores.get(id), matched.get(id)));
        }
        return hits;
    }

    static boolean isDocumentation(String path) {
        return path.endsWith(".md") || path.contains("src/site/") || path.startsWith("docs/") || path.contains("/docs/");
    }

    static boolean isTestPath(String path) {
        return path.contains("src/test/") || path.startsWith("test/");
    }

    /** The context nodes' own chunks (a type: its header and members), then the code they call. */
    private List<Chunk> context(UUID snapshotId, List<Long> nodeIds) {
        List<Chunk> own = jdbc.sql(SELECT + """
                 WHERE c.snapshot_id = :s AND c.node_id IN (
                       SELECT id FROM code_nodes WHERE snapshot_id = :s AND (id IN (:ids) OR parent_id IN (:ids)))
                 ORDER BY (c.node_id IN (:ids)) DESC, c.start_line LIMIT :n""")
                .param("s", snapshotId).param("ids", nodeIds).param("n", PER_CHANNEL)
                .query(this::chunk).list();
        List<Chunk> callees = jdbc.sql(SELECT + """
                 WHERE c.snapshot_id = :s AND c.node_id IN (
                       SELECT e.target_id FROM code_edges e JOIN code_nodes src ON src.id = e.source_id AND src.snapshot_id = e.snapshot_id
                        WHERE e.snapshot_id = :s AND e.kind = 'CALLS' AND (src.id IN (:ids) OR src.parent_id IN (:ids)))
                 ORDER BY c.id LIMIT 10""")
                .param("s", snapshotId).param("ids", nodeIds)
                .query(this::chunk).list();
        List<Chunk> all = new ArrayList<>(own);
        callees.stream().filter(c -> all.stream().noneMatch(o -> o.id() == c.id())).forEach(all::add);
        return all;
    }

    /** Chunks of nodes (or of members of types) whose simple name the question mentions, e.g. "OwnerController". */
    private List<Chunk> bySymbol(UUID snapshotId, List<String> symbols) {
        return jdbc.sql(SELECT + """
                  JOIN code_nodes n ON n.id = c.node_id AND n.snapshot_id = c.snapshot_id
                  LEFT JOIN code_nodes p ON p.id = n.parent_id AND p.snapshot_id = n.snapshot_id
                 WHERE c.snapshot_id = :s AND (lower(n.name) IN (:names) OR lower(p.name) IN (:names))
                 ORDER BY (lower(n.name) IN (:names)) DESC, n.kind IN ('METHOD', 'CONSTRUCTOR'), c.start_line LIMIT :n""")
                .param("s", snapshotId).param("names", symbols).param("n", PER_CHANNEL)
                .query(this::chunk).list();
    }

    private List<Chunk> lexical(UUID snapshotId, List<String> terms) {
        String query = String.join(" | ", terms);
        return jdbc.sql(SELECT + """
                 , to_tsquery('simple', :q) q
                 WHERE c.snapshot_id = :s AND c.text_tsv @@ q
                 ORDER BY ts_rank_cd('{0.1, 0.2, 0.4, 1.0}', c.text_tsv, q) DESC, c.id LIMIT :n""")
                .param("s", snapshotId).param("q", query).param("n", PER_CHANNEL)
                .query(this::chunk).list();
    }

    private List<Chunk> semantic(UUID snapshotId, float[] query, String model) {
        return jdbc.sql(SELECT + """
                 WHERE c.snapshot_id = :s AND c.embedding_model = :m AND c.embedding IS NOT NULL
                 ORDER BY c.embedding <=> CAST(:v AS vector), c.id LIMIT :n""")
                .param("s", snapshotId).param("m", model).param("v", EmbeddingIndexer.literal(query)).param("n", PER_CHANNEL)
                .query(this::chunk).list();
    }

    /** Identifier-looking tokens: CamelCase, camelCase or snake_case words, lowercased. */
    static List<String> symbols(String question) {
        Set<String> result = new LinkedHashSet<>();
        Matcher m = TOKEN.matcher(question);
        while (m.find()) {
            String t = m.group();
            boolean identifier = t.length() >= 3 && (t.chars().skip(1).anyMatch(Character::isUpperCase) || t.contains("_")
                    || (Character.isUpperCase(t.charAt(0)) && t.chars().anyMatch(Character::isLowerCase) && !isSentenceStart(question, m.start())));
            if (identifier) {
                result.add(t.toLowerCase(Locale.ROOT));
            }
        }
        return result.stream().limit(10).toList();
    }

    private static boolean isSentenceStart(String text, int index) {
        String before = text.substring(0, index).stripTrailing();
        return before.isEmpty() || before.endsWith(".") || before.endsWith("?") || before.endsWith("!");
    }

    /** Search terms: words and identifier parts, without stop words; safe for to_tsquery (letters and digits only). */
    static List<String> terms(String question) {
        Set<String> result = new LinkedHashSet<>();
        Matcher m = TOKEN.matcher(question);
        while (m.find()) {
            String t = m.group();
            String lower = t.toLowerCase(Locale.ROOT).replace("_", "");
            if (lower.length() >= 2 && !STOPWORDS.contains(lower)) {
                result.add(lower);
            }
            for (String part : Chunker.splitIdentifiers(t).split(" ")) { // identifier parts
                if (part.length() >= 2 && !STOPWORDS.contains(part)) {
                    result.add(part);
                }
            }
        }
        return result.stream().filter(s -> s.matches("[a-z0-9]+")).limit(20).toList();
    }

    private Chunk chunk(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        Object node = rs.getObject("node_id");
        return new Chunk(rs.getLong("id"), node == null ? null : ((Number) node).longValue(), rs.getString("header"),
                rs.getString("path"), rs.getInt("start_line"), rs.getInt("end_line"), rs.getString("content"));
    }
}
