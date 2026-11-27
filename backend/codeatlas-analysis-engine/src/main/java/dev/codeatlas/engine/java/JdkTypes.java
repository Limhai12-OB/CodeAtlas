package dev.codeatlas.engine.java;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Answers "is this a Java platform type?" by asking the running JDK (class lookup without
 * initialisation). Only {@code java.*} names are ever looked up, never repository code.
 */
final class JdkTypes {

    private static final Pattern QUALIFIED = Pattern.compile("java(\\.[A-Za-z_$][A-Za-z0-9_$]*)+");
    private static final Map<String, Boolean> CACHE = new ConcurrentHashMap<>();

    private JdkTypes() {
    }

    static boolean isJavaLang(String simpleName) {
        return exists("java.lang." + simpleName);
    }

    /** {@code fqn} like {@code java.util.List}; nested types use dots ({@code java.util.Map.Entry}). */
    static boolean exists(String fqn) {
        if (!QUALIFIED.matcher(fqn).matches()) {
            return false;
        }
        return CACHE.computeIfAbsent(fqn, JdkTypes::load);
    }

    private static boolean load(String fqn) {
        // Try as top-level first, then as nested types: a.b.C.D -> a.b.C$D (only past an upper-case segment).
        String candidate = fqn;
        for (int attempt = 0; attempt < 4; attempt++) {
            try {
                Class.forName(candidate, false, ClassLoader.getPlatformClassLoader());
                return true;
            } catch (ClassNotFoundException | LinkageError e) {
                int dot = candidate.lastIndexOf('.');
                if (dot < 0) {
                    return false;
                }
                int previousDot = candidate.lastIndexOf('.', dot - 1);
                if (!Character.isUpperCase(candidate.charAt(previousDot + 1))) {
                    return false;
                }
                candidate = candidate.substring(0, dot) + "$" + candidate.substring(dot + 1);
            }
        }
        return false;
    }
}
