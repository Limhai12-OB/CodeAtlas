package dev.codeatlas.assistant.internal;

import dev.codeatlas.graph.api.GraphFacts.CodeUnit;
import dev.codeatlas.graph.api.GraphFacts.SourceFileUnits;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Splits stored sources into retrieval chunks (decision #55): one per method and constructor (with its
 * Javadoc), one "type header" per type (declaration, annotations, fields), and windows over small
 * configuration and documentation files. Pure function of its input.
 */
final class Chunker {

    /**
     * @param searchHeader indexed with a higher weight than {@code searchBody}: names and endpoints say more than code
     */
    record Draft(long fileId, Long nodeId, int startLine, int endLine, String header, String content, String searchHeader,
            String searchBody) {
    }

    /** Bump when chunk contents or search text change; stored chunks of older formats are rebuilt. */
    static final int FORMAT = 2;

    static final int MAX_MEMBER_LINES = 120;
    static final int WINDOW = 100;
    static final int OVERLAP = 10;
    static final int TYPE_HEADER_LINES = 60;
    static final int TEXT_WINDOW = 60;
    static final int MAX_TEXT_FILE_LINES = 2000;
    static final Set<String> TEXT_EXTENSIONS = Set.of(".properties", ".yml", ".yaml", ".xml", ".sql", ".md", ".gradle",
            ".kts", ".json", ".txt");

    private static final Pattern WORD = Pattern.compile("[A-Za-z][A-Za-z0-9]*|[0-9]+");
    private static final Pattern CAMEL = Pattern.compile("[A-Z]?[a-z0-9]+|[A-Z]+(?![a-z])");

    private Chunker() {
    }

    static List<Draft> chunks(SourceFileUnits file) {
        // NUL means binary or mis-decoded text (e.g. a UTF-16 README read as UTF-8): useless to retrieve, and
        // PostgreSQL text cannot store it, which would fail the whole snapshot's chunk build.
        if (file.text().indexOf('\0') >= 0) {
            return List.of();
        }
        String[] lines = file.text().split("\r?\n", -1);
        String name = file.path().substring(file.path().lastIndexOf('/') + 1);
        if (file.path().endsWith(".java")) {
            return javaChunks(file, lines, name);
        }
        String lower = name.toLowerCase(Locale.ROOT);
        boolean text = TEXT_EXTENSIONS.stream().anyMatch(lower::endsWith);
        if (!text || lines.length > MAX_TEXT_FILE_LINES || file.text().isBlank()) {
            return List.of();
        }
        List<Draft> drafts = new ArrayList<>();
        for (int start = 1; start <= lines.length; start += TEXT_WINDOW - OVERLAP) {
            int end = Math.min(lines.length, start + TEXT_WINDOW - 1);
            drafts.add(draft(file.fileId(), null, start, end, file.path() + ":" + start + "-" + end, lines));
            if (end == lines.length) {
                break;
            }
        }
        return drafts;
    }

    private static List<Draft> javaChunks(SourceFileUnits file, String[] lines, String fileName) {
        List<Draft> drafts = new ArrayList<>();
        List<CodeUnit> units = file.units();
        for (CodeUnit u : units) {
            String label = (u.ownerName() == null ? u.name() : u.ownerName() + "#" + (u.signature() == null ? u.name() : u.signature()))
                    + (u.endpoints().isEmpty() ? "" : " · " + String.join(", ", u.endpoints()));
            switch (u.kind()) {
                case "METHOD", "CONSTRUCTOR" -> {
                    int start = withJavadoc(lines, u.startLine());
                    int end = Math.min(u.endLine(), lines.length);
                    if (end - start + 1 <= MAX_MEMBER_LINES) {
                        drafts.add(draft(file.fileId(), u.id(), start, end, label + " — " + fileName + ":" + start + "-" + end, lines));
                    } else {
                        for (int s = start; s <= end; s += WINDOW - OVERLAP) {
                            int e = Math.min(end, s + WINDOW - 1);
                            drafts.add(draft(file.fileId(), u.id(), s, e, label + " (part) — " + fileName + ":" + s + "-" + e, lines));
                            if (e == end) {
                                break;
                            }
                        }
                    }
                }
                case "CLASS", "INTERFACE", "ENUM", "RECORD", "ANNOTATION" -> {
                    int start = withJavadoc(lines, u.startLine());
                    // Up to the first method/constructor of this type: declaration, annotations, fields.
                    int firstMember = units.stream()
                            .filter(m -> (m.kind().equals("METHOD") || m.kind().equals("CONSTRUCTOR"))
                                    && m.startLine() > u.startLine() && m.endLine() <= u.endLine()
                                    && u.name().equals(m.ownerName()))
                            .mapToInt(m -> withJavadoc(lines, m.startLine()))
                            .min().orElse(u.endLine() + 1);
                    int end = Math.min(Math.min(firstMember - 1, u.endLine()), Math.min(lines.length, start + TYPE_HEADER_LINES - 1));
                    if (end >= start) {
                        String kind = u.kind().toLowerCase(Locale.ROOT);
                        drafts.add(draft(file.fileId(), u.id(), start, end,
                                kind + " " + u.qualifiedName() + " — " + fileName + ":" + start + "-" + end, lines));
                    }
                }
                default -> {
                    // fields are part of their type's header chunk
                }
            }
        }
        return drafts;
    }

    /** Moves the start up over a Javadoc/comment block directly above (at most 30 lines). */
    static int withJavadoc(String[] lines, int startLine) {
        int start = startLine;
        int i = startLine - 2; // index of the line above
        int limit = Math.max(0, startLine - 31);
        if (i >= 0 && lines[i].trim().endsWith("*/")) {
            while (i >= limit) {
                String t = lines[i].trim();
                start = i + 1;
                if (t.startsWith("/**") || t.startsWith("/*")) {
                    return start;
                }
                if (!t.startsWith("*") && !t.endsWith("*/")) {
                    return startLine; // not a comment block after all
                }
                i--;
            }
            return startLine;
        }
        return start;
    }

    private static Draft draft(long fileId, Long nodeId, int start, int end, String header, String[] lines) {
        StringBuilder content = new StringBuilder();
        for (int i = start; i <= end && i <= lines.length; i++) {
            content.append(lines[i - 1]).append('\n');
        }
        String text = content.toString();
        return new Draft(fileId, nodeId, start, end, header, text, header + " " + splitIdentifiers(header),
                text + "\n" + splitIdentifiers(text));
    }

    /**
     * Every word on its own plus identifier parts: "findOwnerById" → "findownerbyid find owner by id",
     * "spring.datasource.url" → "spring datasource url". Postgres' parser keeps dotted names and URLs as one
     * token, and plain-language questions need the parts.
     */
    static String splitIdentifiers(String text) {
        Set<String> words = new LinkedHashSet<>();
        Matcher m = WORD.matcher(text);
        while (m.find()) {
            String word = m.group();
            words.add(word.toLowerCase(Locale.ROOT));
            Matcher parts = CAMEL.matcher(word);
            List<String> found = new ArrayList<>();
            while (parts.find()) {
                found.add(parts.group().toLowerCase(Locale.ROOT));
            }
            if (found.size() > 1) {
                words.addAll(found);
            }
        }
        return String.join(" ", words);
    }
}
