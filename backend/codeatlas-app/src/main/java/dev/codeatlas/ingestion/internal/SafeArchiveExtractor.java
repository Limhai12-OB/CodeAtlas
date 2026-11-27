package dev.codeatlas.ingestion.internal;

import dev.codeatlas.engine.common.CancellationToken;
import dev.codeatlas.engine.common.ProgressListener;
import dev.codeatlas.ingestion.api.IngestionException;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.regex.Pattern;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;

/**
 * Extracts untrusted archives (decision #6, docs/01-architecture.md §5).
 *
 * <p>Defences:
 * <ul>
 *   <li><b>Path traversal / absolute paths / NUL bytes / drive letters</b>: the whole archive is rejected.</li>
 *   <li><b>Symbolic and hard links, devices, FIFOs</b>: never created; counted and skipped.</li>
 *   <li><b>Zip bombs</b>: limits on entry count, bytes per entry, total bytes and expansion ratio,
 *       all enforced on bytes actually written (headers are not trusted).</li>
 *   <li><b>Overwrites</b>: files are opened with {@code CREATE_NEW}; duplicate entries reject the archive.</li>
 *   <li><b>Depth / path length</b>: bounded.</li>
 * </ul>
 * If the archive holds a single top-level directory (GitHub tarballs, zipped folders), that directory
 * becomes the returned root.
 */
final class SafeArchiveExtractor {

    enum Format { ZIP, TAR_GZ }

    record Limits(int maxEntries, long maxTotalBytes, long maxEntryBytes, int maxCompressionRatio, int maxDepth,
            int maxPathLength) {
    }

    record Result(Path root, long entries, long bytes, long skippedLinks, long skippedSpecial) {
    }

    private static final Pattern DRIVE_LETTER = Pattern.compile("^[A-Za-z]:.*");
    /** Ratio is only meaningful once a non-trivial amount has been written. */
    private static final long RATIO_GRACE_BYTES = 1024 * 1024;
    private static final int PROGRESS_EVERY = 200;

    private final Limits limits;

    SafeArchiveExtractor(Limits limits) {
        this.limits = limits;
    }

    Result extract(Path archive, Format format, Path destination, ProgressListener progress, CancellationToken cancel) {
        try {
            Files.createDirectories(destination);
            Path dest = destination.toRealPath();
            Counters counters = new Counters(Files.size(archive));
            switch (format) {
                case ZIP -> extractZip(archive, dest, counters, progress, cancel);
                case TAR_GZ -> extractTarGz(archive, dest, counters, progress, cancel);
            }
            progress.onProgress(counters.entries, counters.entries, "Extracted " + counters.entries + " entries");
            return new Result(singleTopLevelDirectory(dest), counters.entries, counters.bytes, counters.skippedLinks,
                    counters.skippedSpecial);
        } catch (IngestionException e) {
            throw e;
        } catch (IOException e) {
            throw new IngestionException("archive-corrupt", "The archive is corrupt or not a supported format", e);
        }
    }

    private void extractZip(Path archive, Path dest, Counters counters, ProgressListener progress,
            CancellationToken cancel) throws IOException {
        try (ZipFile zip = ZipFile.builder().setPath(archive).get()) {
            Enumeration<ZipArchiveEntry> entries = zip.getEntriesInPhysicalOrder();
            while (entries.hasMoreElements()) {
                ZipArchiveEntry entry = entries.nextElement();
                counters.nextEntry(cancel, progress);
                if (entry.isUnixSymlink()) {
                    counters.skippedLinks++;
                    continue;
                }
                int fileType = entry.getUnixMode() & 0170000;
                boolean special = fileType != 0 && fileType != 0100000 && fileType != 0040000;
                if (special) {
                    counters.skippedSpecial++;
                    continue;
                }
                Path target = resolveSafely(dest, entry.getName());
                if (target == null) {
                    continue; // the archive root itself ("./")
                }
                if (entry.isDirectory()) {
                    createDirectory(target);
                    continue;
                }
                if (!zip.canReadEntryData(entry)) {
                    throw unsafe("entry '" + display(entry.getName()) + "' is encrypted or uses an unsupported compression method");
                }
                try (InputStream in = zip.getInputStream(entry)) {
                    writeFile(in, target, entry.getName(), counters);
                }
            }
        }
    }

    private void extractTarGz(Path archive, Path dest, Counters counters, ProgressListener progress,
            CancellationToken cancel) throws IOException {
        try (InputStream raw = new BufferedInputStream(Files.newInputStream(archive));
                GzipCompressorInputStream gz = new GzipCompressorInputStream(raw);
                TarArchiveInputStream tar = new TarArchiveInputStream(gz)) {
            TarArchiveEntry entry;
            while ((entry = tar.getNextEntry()) != null) {
                counters.nextEntry(cancel, progress);
                if (entry.isSymbolicLink() || entry.isLink()) {
                    counters.skippedLinks++;
                    continue;
                }
                if (entry.isCharacterDevice() || entry.isBlockDevice() || entry.isFIFO()) {
                    counters.skippedSpecial++;
                    continue;
                }
                Path target = resolveSafely(dest, entry.getName());
                if (target == null) {
                    continue;
                }
                if (entry.isDirectory()) {
                    createDirectory(target);
                    continue;
                }
                if (!entry.isFile()) {
                    counters.skippedSpecial++;
                    continue;
                }
                writeFile(tar, target, entry.getName(), counters);
            }
        }
    }

    /** Validates an entry name and maps it into {@code dest}. Returns null for the root entry itself. */
    Path resolveSafely(Path dest, String rawName) {
        if (rawName == null || rawName.indexOf('\0') >= 0) {
            throw unsafe("entry name contains a NUL byte");
        }
        String name = rawName.replace('\\', '/');
        if (name.startsWith("/") || DRIVE_LETTER.matcher(name).matches()) {
            throw unsafe("entry '" + display(rawName) + "' has an absolute path");
        }
        if (name.length() > limits.maxPathLength()) {
            throw unsafe("entry path is longer than " + limits.maxPathLength() + " characters");
        }
        List<String> segments = new ArrayList<>();
        for (String segment : name.split("/")) {
            if (segment.isEmpty() || segment.equals(".")) {
                continue;
            }
            if (segment.equals("..")) {
                throw unsafe("entry '" + display(rawName) + "' escapes the extraction directory");
            }
            segments.add(segment);
        }
        if (segments.isEmpty()) {
            return null;
        }
        if (segments.size() > limits.maxDepth()) {
            throw unsafe("entry '" + display(rawName) + "' is nested deeper than " + limits.maxDepth() + " levels");
        }
        Path target = dest.resolve(String.join("/", segments)).normalize();
        if (!target.startsWith(dest) || target.equals(dest)) {
            throw unsafe("entry '" + display(rawName) + "' escapes the extraction directory");
        }
        return target;
    }

    private void createDirectory(Path target) throws IOException {
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
            throw unsafe("entry '" + target.getFileName() + "' is both a file and a directory");
        }
        Files.createDirectories(target);
    }

    private void writeFile(InputStream in, Path target, String name, Counters counters) throws IOException {
        Files.createDirectories(target.getParent());
        long written = 0;
        byte[] buffer = new byte[64 * 1024];
        try (OutputStream out = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            int n;
            while ((n = in.read(buffer)) != -1) {
                written += n;
                counters.bytes += n;
                if (written > limits.maxEntryBytes()) {
                    throw unsafe("entry '" + display(name) + "' is larger than " + mb(limits.maxEntryBytes()));
                }
                if (counters.bytes > limits.maxTotalBytes()) {
                    throw unsafe("archive expands to more than " + mb(limits.maxTotalBytes()));
                }
                if (counters.bytes > RATIO_GRACE_BYTES
                        && counters.bytes > counters.archiveBytes * (long) limits.maxCompressionRatio()) {
                    throw unsafe("archive expands more than " + limits.maxCompressionRatio()
                            + "× its size (possible zip bomb)");
                }
                out.write(buffer, 0, n);
            }
        } catch (java.nio.file.FileAlreadyExistsException e) {
            throw unsafe("archive contains duplicate entry '" + display(name) + "'");
        }
    }

    private static Path singleTopLevelDirectory(Path dest) throws IOException {
        Path only = null;
        try (DirectoryStream<Path> children = Files.newDirectoryStream(dest)) {
            for (Path child : children) {
                if (only != null) {
                    return dest;
                }
                only = child;
            }
        }
        return only != null && Files.isDirectory(only, LinkOption.NOFOLLOW_LINKS) ? only : dest;
    }

    private final class Counters {
        final long archiveBytes;
        long entries;
        long bytes;
        long skippedLinks;
        long skippedSpecial;

        Counters(long archiveBytes) {
            this.archiveBytes = Math.max(archiveBytes, 1);
        }

        void nextEntry(CancellationToken cancel, ProgressListener progress) {
            if (++entries > limits.maxEntries()) {
                throw unsafe("archive has more than " + limits.maxEntries() + " entries");
            }
            cancel.throwIfCancelled();
            if (entries % PROGRESS_EVERY == 0) {
                progress.onProgress(entries, -1, "Extracted " + entries + " entries");
            }
        }
    }

    private static IngestionException unsafe(String reason) {
        return new IngestionException("archive-unsafe", "Archive rejected: " + reason);
    }

    /** Entry names come from the archive; keep them short and printable in user-facing messages. */
    private static String display(String name) {
        String printable = name.replaceAll("\\p{Cntrl}", "?");
        return printable.length() > 120 ? printable.substring(0, 117) + "..." : printable;
    }

    private static String mb(long bytes) {
        return (bytes / (1024 * 1024)) + " MB";
    }
}
