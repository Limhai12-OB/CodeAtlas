package dev.codeatlas.engine.inventory;

import dev.codeatlas.engine.inventory.ProjectInventory.FileKind;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Classifies files by name and location only. File contents are never read here. */
final class FileClassifier {

    private static final Map<String, String> LANGUAGE_BY_EXTENSION = Map.ofEntries(
            Map.entry("java", "Java"), Map.entry("kt", "Kotlin"), Map.entry("kts", "Kotlin"),
            Map.entry("groovy", "Groovy"), Map.entry("gradle", "Groovy"), Map.entry("scala", "Scala"),
            Map.entry("xml", "XML"), Map.entry("yml", "YAML"), Map.entry("yaml", "YAML"),
            Map.entry("properties", "Properties"), Map.entry("sql", "SQL"), Map.entry("json", "JSON"),
            Map.entry("js", "JavaScript"), Map.entry("jsx", "JavaScript"), Map.entry("mjs", "JavaScript"),
            Map.entry("cjs", "JavaScript"), Map.entry("ts", "TypeScript"), Map.entry("tsx", "TypeScript"),
            Map.entry("html", "HTML"), Map.entry("htm", "HTML"), Map.entry("css", "CSS"), Map.entry("scss", "CSS"),
            Map.entry("md", "Markdown"), Map.entry("adoc", "AsciiDoc"), Map.entry("txt", "Text"),
            Map.entry("rst", "Text"), Map.entry("sh", "Shell"), Map.entry("bat", "Shell"), Map.entry("cmd", "Shell"),
            Map.entry("py", "Python"), Map.entry("go", "Go"), Map.entry("svg", "SVG"));

    private static final Set<String> BINARY_EXTENSIONS = Set.of(
            "jar", "war", "ear", "class", "zip", "gz", "tgz", "bz2", "xz", "7z", "rar",
            "png", "jpg", "jpeg", "gif", "ico", "bmp", "webp", "pdf",
            "woff", "woff2", "ttf", "eot", "otf", "so", "dll", "dylib", "exe", "bin",
            "mp3", "mp4", "mov", "avi", "keystore", "jks", "p12");

    private static final Set<String> PROGRAMMING_LANGUAGES =
            Set.of("Java", "Kotlin", "Groovy", "Scala", "JavaScript", "TypeScript", "Python", "Go");

    private static final Set<String> RESOURCE_LANGUAGES =
            Set.of("XML", "YAML", "Properties", "SQL", "JSON", "HTML", "CSS", "SVG");

    private static final Set<String> DOC_LANGUAGES = Set.of("Markdown", "AsciiDoc", "Text");

    private static final Set<String> BUILD_FILE_NAMES = Set.of(
            "pom.xml", "build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts",
            "gradle.properties", "mvnw", "mvnw.cmd", "gradlew", "gradlew.bat");

    /** {@code src/<set>/...} where the source set name marks tests (test, integrationTest, it, ...). */
    private static final Pattern TEST_SOURCE_SET = Pattern.compile("(^|/)src/([^/]*test[^/]*|it)/", Pattern.CASE_INSENSITIVE);
    private static final Pattern RESOURCES_DIR = Pattern.compile("(^|/)src/[^/]+/resources/");

    private FileClassifier() {
    }

    record Classification(String language, FileKind kind) {
    }

    static Classification classify(String relativePath) {
        String name = relativePath.substring(relativePath.lastIndexOf('/') + 1);
        String lower = name.toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        String ext = dot > 0 ? lower.substring(dot + 1) : "";

        if (BINARY_EXTENSIONS.contains(ext)) {
            return new Classification("Binary", FileKind.BINARY);
        }
        String language = lower.equals("dockerfile") ? "Docker" : LANGUAGE_BY_EXTENSION.getOrDefault(ext, "Other");

        if (BUILD_FILE_NAMES.contains(lower) || ext.equals("gradle")) {
            return new Classification(language, FileKind.BUILD);
        }
        if (DOC_LANGUAGES.contains(language)) {
            return new Classification(language, FileKind.DOCUMENTATION);
        }
        if (PROGRAMMING_LANGUAGES.contains(language)) {
            boolean test = TEST_SOURCE_SET.matcher(relativePath).find();
            return new Classification(language, test ? FileKind.TEST_SOURCE : FileKind.SOURCE);
        }
        if (RESOURCES_DIR.matcher(relativePath).find() || RESOURCE_LANGUAGES.contains(language)) {
            return new Classification(language, FileKind.RESOURCE);
        }
        return new Classification(language, FileKind.OTHER);
    }

    static boolean isTestSourceSet(String sourceSetName) {
        String lower = sourceSetName.toLowerCase(Locale.ROOT);
        return lower.contains("test") || lower.equals("it");
    }
}
