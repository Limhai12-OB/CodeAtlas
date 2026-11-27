package dev.codeatlas.engine;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Properties;

/**
 * Identity of the analysis engine build. The version is recorded on every analysis snapshot
 * so results can be traced back to the engine that produced them.
 *
 * <p>The engine is a framework-free library: it must never depend on Spring, a database or HTTP.
 * This is enforced by {@code EngineIndependenceTest}.
 */
public final class EngineInfo {

    private static final String VERSION = loadVersion();

    private EngineInfo() {
    }

    public static String version() {
        return VERSION;
    }

    private static String loadVersion() {
        try (InputStream in = EngineInfo.class.getResourceAsStream("/codeatlas-engine.properties")) {
            if (in == null) {
                throw new IllegalStateException("codeatlas-engine.properties missing from classpath");
            }
            Properties props = new Properties();
            props.load(in);
            return props.getProperty("engine.version");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
