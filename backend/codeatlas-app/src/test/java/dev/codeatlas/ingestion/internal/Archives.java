package dev.codeatlas.ingestion.internal;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;

/** Builds (possibly malicious) archives in tests, so no hostile files are committed to the repo. */
final class Archives {

    private Archives() {
    }

    static ZipBuilder zip(Path target) throws IOException {
        return new ZipBuilder(target);
    }

    static TarBuilder tarGz(Path target) throws IOException {
        return new TarBuilder(target);
    }

    static final class ZipBuilder implements AutoCloseable {
        private final ZipArchiveOutputStream out;

        ZipBuilder(Path target) throws IOException {
            this.out = new ZipArchiveOutputStream(Files.newOutputStream(target));
        }

        ZipBuilder file(String name, String content) throws IOException {
            return file(name, content.getBytes(StandardCharsets.UTF_8));
        }

        ZipBuilder file(String name, byte[] content) throws IOException {
            ZipArchiveEntry e = new ZipArchiveEntry(name);
            out.putArchiveEntry(e);
            out.write(content);
            out.closeArchiveEntry();
            return this;
        }

        /** Highly compressible entry of {@code size} zero bytes, streamed (zip-bomb material). */
        ZipBuilder zeros(String name, long size) throws IOException {
            out.putArchiveEntry(new ZipArchiveEntry(name));
            byte[] chunk = new byte[64 * 1024];
            for (long written = 0; written < size; written += chunk.length) {
                out.write(chunk, 0, (int) Math.min(chunk.length, size - written));
            }
            out.closeArchiveEntry();
            return this;
        }

        ZipBuilder dir(String name) throws IOException {
            out.putArchiveEntry(new ZipArchiveEntry(name.endsWith("/") ? name : name + "/"));
            out.closeArchiveEntry();
            return this;
        }

        ZipBuilder symlink(String name, String linkTarget) throws IOException {
            ZipArchiveEntry e = new ZipArchiveEntry(name);
            e.setUnixMode(0120777);
            out.putArchiveEntry(e);
            out.write(linkTarget.getBytes(StandardCharsets.UTF_8));
            out.closeArchiveEntry();
            return this;
        }

        @Override
        public void close() throws IOException {
            out.close();
        }
    }

    static final class TarBuilder implements AutoCloseable {
        private final TarArchiveOutputStream out;

        TarBuilder(Path target) throws IOException {
            OutputStream gz = new GzipCompressorOutputStream(Files.newOutputStream(target));
            this.out = new TarArchiveOutputStream(gz);
            this.out.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
        }

        TarBuilder file(String name, String content) throws IOException {
            byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
            TarArchiveEntry e = new TarArchiveEntry(name);
            e.setSize(bytes.length);
            out.putArchiveEntry(e);
            out.write(bytes);
            out.closeArchiveEntry();
            return this;
        }

        TarBuilder link(String name, String target, byte type) throws IOException {
            TarArchiveEntry e = new TarArchiveEntry(name, type);
            e.setLinkName(target);
            out.putArchiveEntry(e);
            out.closeArchiveEntry();
            return this;
        }

        @Override
        public void close() throws IOException {
            out.close();
        }
    }
}
