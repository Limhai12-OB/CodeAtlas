package dev.codeatlas.engine.java;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.Problem;
import com.github.javaparser.ast.CompilationUnit;
import dev.codeatlas.engine.common.AnalysisCancelledException;
import dev.codeatlas.engine.common.CancellationToken;
import dev.codeatlas.engine.common.ProgressListener;
import dev.codeatlas.engine.model.Diagnostic;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Parses Java files in parallel. JavaParser instances are not thread-safe, so each task builds its own.
 * Syntax errors become {@link Diagnostic.Category#PARSE_ERROR} diagnostics; a partially recovered AST is
 * still used when JavaParser produces one.
 */
final class SourceParser {

    record Input(String path, String modulePath, boolean test) {
    }

    record Output(List<ParsedUnit> units, List<Diagnostic> diagnostics, int filesWithErrors) {
    }

    private final int threads;

    SourceParser(int threads) {
        this.threads = Math.max(1, threads);
    }

    Output parse(Path root, List<Input> inputs, ProgressListener progress, CancellationToken cancel) {
        ExecutorService pool = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "codeatlas-parse");
            t.setDaemon(true);
            return t;
        });
        AtomicInteger done = new AtomicInteger();
        try {
            List<Future<Result>> futures = new ArrayList<>();
            for (Input input : inputs) {
                futures.add(pool.submit(() -> {
                    cancel.throwIfCancelled();
                    Result r = parseOne(root, input);
                    int n = done.incrementAndGet();
                    progress.onProgress(n, inputs.size(), "Parsed " + n + " of " + inputs.size() + " files");
                    return r;
                }));
            }
            List<ParsedUnit> units = new ArrayList<>();
            List<Diagnostic> diagnostics = new ArrayList<>();
            int withErrors = 0;
            for (Future<Result> f : futures) {
                Result r = f.get();
                if (r.unit != null) {
                    units.add(r.unit);
                }
                diagnostics.addAll(r.diagnostics);
                if (!r.diagnostics.isEmpty()) {
                    withErrors++;
                }
            }
            return new Output(units, diagnostics, withErrors);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof AnalysisCancelledException cancelled) {
                throw cancelled;
            }
            throw new IllegalStateException("Parsing failed", e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AnalysisCancelledException();
        } finally {
            pool.shutdownNow();
        }
    }

    private record Result(ParsedUnit unit, List<Diagnostic> diagnostics) {
    }

    private static Result parseOne(Path root, Input input) {
        String source;
        try {
            source = decode(Files.readAllBytes(root.resolve(input.path())));
        } catch (IOException e) {
            return new Result(null, List.of(new Diagnostic(Diagnostic.Category.SKIPPED_FILE, input.path(), 0,
                    "File could not be read", null)));
        }
        ParserConfiguration config = new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_25)
                .setAttributeComments(true); // token storage stays on: source positions depend on it
        ParseResult<CompilationUnit> result;
        try {
            result = new JavaParser(config).parse(source);
        } catch (RuntimeException | StackOverflowError e) {
            return new Result(null, List.of(new Diagnostic(Diagnostic.Category.PARSE_ERROR, input.path(), 0,
                    "Parser failed on this file", null)));
        }
        List<Diagnostic> diagnostics = new ArrayList<>();
        if (!result.isSuccessful()) {
            Problem first = result.getProblems().getFirst();
            int line = first.getLocation().flatMap(l -> l.getBegin().getRange()).map(r -> r.begin.line).orElse(0);
            String message = first.getMessage();
            diagnostics.add(new Diagnostic(Diagnostic.Category.PARSE_ERROR, input.path(), line,
                    message.length() > 300 ? message.substring(0, 297) + "..." : message, null));
        }
        ParsedUnit unit = result.getResult()
                .map(cu -> ParsedUnit.of(input.path(), input.modulePath(), input.test(), cu))
                .orElse(null);
        return new Result(unit, diagnostics);
    }

    /** UTF-8 when valid (the norm), otherwise ISO-8859-1 so legacy-encoded files still parse. */
    private static String decode(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return new String(bytes, StandardCharsets.ISO_8859_1);
        }
    }
}
