package dev.codeatlas.ingestion.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.codeatlas.engine.common.AnalysisCancelledException;
import dev.codeatlas.engine.common.CancellationToken;
import dev.codeatlas.engine.common.ProgressListener;
import dev.codeatlas.ingestion.api.IngestionException;
import dev.codeatlas.ingestion.internal.SafeArchiveExtractor.Format;
import dev.codeatlas.ingestion.internal.SafeArchiveExtractor.Limits;
import dev.codeatlas.ingestion.internal.SafeArchiveExtractor.Result;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.apache.commons.compress.archivers.tar.TarConstants;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Hostile-archive suite (M2 exit criterion). */
class SafeArchiveExtractorTest {

    static final Limits LIMITS = new Limits(1_000, 10L * 1024 * 1024, 4L * 1024 * 1024, 100, 16, 512);

    @TempDir
    Path tmp;

    final SafeArchiveExtractor extractor = new SafeArchiveExtractor(LIMITS);

    Path archive(String name) {
        return tmp.resolve(name);
    }

    Path dest() {
        return tmp.resolve("out");
    }

    Result extract(Path archive, Format format) {
        return extractor.extract(archive, format, dest(), ProgressListener.NONE, CancellationToken.NONE);
    }

    void assertRejected(Path archive, Format format, String messagePart) {
        assertThatThrownBy(() -> extract(archive, format))
                .isInstanceOf(IngestionException.class)
                .hasMessageContaining(messagePart)
                .satisfies(e -> assertThat(((IngestionException) e).code()).isEqualTo("archive-unsafe"));
        assertThat(tmp.resolve("evil.txt")).doesNotExist();
        assertThat(tmp.getParent().resolve("evil.txt")).doesNotExist();
    }

    @Nested
    class Valid {

        @Test
        void extractsFilesAndStripsSingleTopLevelDirectory() throws IOException {
            try (var zip = Archives.zip(archive("a.zip"))) {
                zip.dir("petclinic-main/").file("petclinic-main/pom.xml", "<project/>")
                        .file("petclinic-main/src/main/java/App.java", "class App {}");
            }
            Result r = extract(archive("a.zip"), Format.ZIP);

            assertThat(r.root()).isEqualTo(dest().toRealPath().resolve("petclinic-main"));
            assertThat(r.root().resolve("src/main/java/App.java")).hasContent("class App {}");
            assertThat(r.entries()).isEqualTo(3);
        }

        @Test
        void keepsRootWhenArchiveHasSeveralTopLevelEntries() throws IOException {
            try (var zip = Archives.zip(archive("a.zip"))) {
                zip.file("pom.xml", "<project/>").file("src/App.java", "class App {}");
            }
            assertThat(extract(archive("a.zip"), Format.ZIP).root()).isEqualTo(dest().toRealPath());
        }

        @Test
        void extractsGitHubStyleTarball() throws IOException {
            try (var tar = Archives.tarGz(archive("a.tar.gz"))) {
                tar.file("owner-repo-abc123/README.md", "# hi").file("owner-repo-abc123/src/A.java", "class A {}");
            }
            Result r = extract(archive("a.tar.gz"), Format.TAR_GZ);
            assertThat(r.root().getFileName().toString()).isEqualTo("owner-repo-abc123");
            assertThat(r.root().resolve("src/A.java")).exists();
        }

        @Test
        void normalisesWindowsSeparatorsAndDotSegments() throws IOException {
            try (var zip = Archives.zip(archive("a.zip"))) {
                zip.file("proj\\src\\A.java", "a").file("./proj/./B.java", "b");
            }
            Result r = extract(archive("a.zip"), Format.ZIP);
            assertThat(r.root().resolve("src/A.java")).exists();
            assertThat(r.root().resolve("B.java")).exists();
        }
    }

    @Nested
    class PathTraversal {

        @Test
        void zipSlipIsRejected() throws IOException {
            try (var zip = Archives.zip(archive("slip.zip"))) {
                zip.file("ok.txt", "ok").file("../evil.txt", "pwned");
            }
            assertRejected(archive("slip.zip"), Format.ZIP, "escapes the extraction directory");
        }

        @Test
        void nestedTraversalIsRejected() throws IOException {
            try (var zip = Archives.zip(archive("slip.zip"))) {
                zip.file("a/b/../../../evil.txt", "pwned");
            }
            assertRejected(archive("slip.zip"), Format.ZIP, "escapes the extraction directory");
        }

        @Test
        void backslashTraversalIsRejected() throws IOException {
            try (var zip = Archives.zip(archive("slip.zip"))) {
                zip.file("..\\evil.txt", "pwned");
            }
            assertRejected(archive("slip.zip"), Format.ZIP, "escapes the extraction directory");
        }

        @Test
        void absolutePathIsRejected() throws IOException {
            try (var zip = Archives.zip(archive("abs.zip"))) {
                zip.file("/tmp/evil.txt", "pwned");
            }
            assertRejected(archive("abs.zip"), Format.ZIP, "absolute path");
        }

        @Test
        void windowsDrivePathIsRejected() throws IOException {
            try (var zip = Archives.zip(archive("abs.zip"))) {
                zip.file("C:/Windows/evil.txt", "pwned");
            }
            assertRejected(archive("abs.zip"), Format.ZIP, "absolute path");
        }

        @Test
        void tarTraversalIsRejected() throws IOException {
            try (var tar = Archives.tarGz(archive("slip.tar.gz"))) {
                tar.file("repo/../../evil.txt", "pwned");
            }
            assertRejected(archive("slip.tar.gz"), Format.TAR_GZ, "escapes the extraction directory");
        }

        @Test
        void excessiveDepthIsRejected() throws IOException {
            try (var zip = Archives.zip(archive("deep.zip"))) {
                zip.file("a/".repeat(20) + "f.txt", "x");
            }
            assertRejected(archive("deep.zip"), Format.ZIP, "nested deeper than");
        }
    }

    @Nested
    class Links {

        @Test
        void zipSymlinksAreSkippedNotCreated() throws IOException {
            try (var zip = Archives.zip(archive("link.zip"))) {
                zip.file("repo/App.java", "class App {}").symlink("repo/passwd", "/etc/passwd");
            }
            Result r = extract(archive("link.zip"), Format.ZIP);

            assertThat(r.skippedLinks()).isEqualTo(1);
            assertThat(r.root().resolve("passwd")).doesNotExist();
            assertNoSymlinks(dest());
        }

        @Test
        void tarSymlinksAndHardlinksAreSkipped() throws IOException {
            try (var tar = Archives.tarGz(archive("link.tar.gz"))) {
                tar.file("repo/A.java", "class A {}")
                        .link("repo/sym", "/etc/passwd", TarConstants.LF_SYMLINK)
                        .link("repo/hard", "/etc/passwd", TarConstants.LF_LINK);
            }
            Result r = extract(archive("link.tar.gz"), Format.TAR_GZ);

            assertThat(r.skippedLinks()).isEqualTo(2);
            assertNoSymlinks(dest());
        }

        @Test
        void symlinkThenFileThroughItCannotEscape() throws IOException {
            // Classic two-step attack: create link "x" -> outside, then write "x/evil.txt".
            try (var tar = Archives.tarGz(archive("two-step.tar.gz"))) {
                tar.link("x", tmp.toString(), TarConstants.LF_SYMLINK).file("x/evil.txt", "pwned");
            }
            extract(archive("two-step.tar.gz"), Format.TAR_GZ);
            assertThat(tmp.resolve("evil.txt")).doesNotExist();
            assertThat(dest().resolve("x/evil.txt")).exists(); // landed inside, as a regular directory
            assertNoSymlinks(dest());
        }
    }

    @Nested
    class Bombs {

        @Test
        void tooManyEntriesIsRejected() throws IOException {
            try (var zip = Archives.zip(archive("many.zip"))) {
                for (int i = 0; i <= LIMITS.maxEntries(); i++) {
                    zip.file("f" + i, "");
                }
            }
            assertRejected(archive("many.zip"), Format.ZIP, "more than 1000 entries");
        }

        @Test
        void oversizedEntryIsRejected() throws IOException {
            // Random bytes are incompressible, so the per-entry limit (not the ratio check) is what trips.
            byte[] random = new byte[(int) LIMITS.maxEntryBytes() + 1];
            new java.util.Random(42).nextBytes(random);
            try (var zip = Archives.zip(archive("big.zip"))) {
                zip.file("big.bin", random);
            }
            assertRejected(archive("big.zip"), Format.ZIP, "larger than");
        }

        @Test
        void highCompressionRatioIsRejected() throws IOException {
            // ~3 MB of zeros compresses to a few KB: far beyond the 100x ratio limit.
            try (var zip = Archives.zip(archive("bomb.zip"))) {
                zip.zeros("zeros.bin", 3L * 1024 * 1024);
            }
            assertRejected(archive("bomb.zip"), Format.ZIP, "possible zip bomb");
        }

        @Test
        void totalExtractedSizeIsCapped() throws IOException {
            SafeArchiveExtractor strictTotal = new SafeArchiveExtractor(
                    new Limits(1000, 2L * 1024 * 1024, 4L * 1024 * 1024, 1_000_000, 16, 512));
            try (var zip = Archives.zip(archive("total.zip"))) {
                zip.zeros("a.bin", 1536 * 1024).zeros("b.bin", 1536 * 1024);
            }
            assertThatThrownBy(() -> strictTotal.extract(archive("total.zip"), Format.ZIP, dest(),
                    ProgressListener.NONE, CancellationToken.NONE))
                    .isInstanceOf(IngestionException.class)
                    .hasMessageContaining("expands to more than 2 MB");
        }
    }

    @Nested
    class Malformed {

        @Test
        void duplicateEntryIsRejected() throws IOException {
            try (var zip = Archives.zip(archive("dup.zip"))) {
                zip.file("a.txt", "first").file("a.txt", "second");
            }
            assertRejected(archive("dup.zip"), Format.ZIP, "duplicate entry");
        }

        @Test
        void fileAndDirectoryWithSameNameIsRejected() throws IOException {
            try (var zip = Archives.zip(archive("clash.zip"))) {
                zip.file("a", "file").dir("a/");
            }
            assertRejected(archive("clash.zip"), Format.ZIP, "both a file and a directory");
        }

        @Test
        void garbageIsReportedAsCorrupt() throws IOException {
            Files.writeString(archive("junk.zip"), "this is not a zip file");
            assertThatThrownBy(() -> extract(archive("junk.zip"), Format.ZIP))
                    .isInstanceOf(IngestionException.class)
                    .satisfies(e -> assertThat(((IngestionException) e).code()).isEqualTo("archive-corrupt"));
        }

        @Test
        void truncatedTarballIsReportedAsCorrupt() throws IOException {
            try (var tar = Archives.tarGz(archive("t.tar.gz"))) {
                tar.file("repo/A.java", "x".repeat(10_000));
            }
            byte[] bytes = Files.readAllBytes(archive("t.tar.gz"));
            Files.write(archive("t.tar.gz"), java.util.Arrays.copyOf(bytes, bytes.length / 2));
            assertThatThrownBy(() -> extract(archive("t.tar.gz"), Format.TAR_GZ))
                    .isInstanceOf(IngestionException.class)
                    .satisfies(e -> assertThat(((IngestionException) e).code()).isEqualTo("archive-corrupt"));
        }
    }

    @Test
    void honoursCancellation() throws IOException {
        try (var zip = Archives.zip(archive("a.zip"))) {
            zip.file("a", "1").file("b", "2");
        }
        assertThatThrownBy(() -> extractor.extract(archive("a.zip"), Format.ZIP, dest(), ProgressListener.NONE,
                () -> true)).isInstanceOf(AnalysisCancelledException.class);
    }

    private static void assertNoSymlinks(Path root) throws IOException {
        try (Stream<Path> all = Files.walk(root)) {
            assertThat(all.filter(p -> Files.isSymbolicLink(p))).isEmpty();
        }
        try (Stream<Path> all = Files.walk(root)) {
            assertThat(all.allMatch(p -> Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)
                    || Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))).isTrue();
        }
    }
}
