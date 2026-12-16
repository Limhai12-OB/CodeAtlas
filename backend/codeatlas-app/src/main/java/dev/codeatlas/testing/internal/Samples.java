package dev.codeatlas.testing.internal;

import java.util.Locale;
import java.util.Set;

/** Sample values for Java types as written in source ({@code Long}, {@code Optional<String>}, {@code List<Pet>}). */
final class Samples {

    private static final Set<String> INTEGERS = Set.of("int", "integer", "long", "short", "byte", "biginteger");
    private static final Set<String> DECIMALS = Set.of("double", "float", "bigdecimal", "number");
    private static final Set<String> COLLECTIONS = Set.of("list", "set", "collection", "iterable", "sortedset",
            "arraylist", "hashset", "linkedhashset", "treeset", "linkedlist");
    private static final Set<String> MAPS = Set.of("map", "hashmap", "linkedhashmap", "treemap", "sortedmap", "multivaluemap");

    private Samples() {
    }

    /**
     * A sample as text, for paths, query parameters, headers and cookies.
     *
     * @param identifier true for path variables, where a String is most often an id
     */
    static String text(String type, boolean identifier) {
        String t = base(type);
        if (INTEGERS.contains(t) || DECIMALS.contains(t)) {
            return "1";
        }
        return switch (t) {
            case "boolean" -> "true";
            case "char", "character" -> "a";
            case "uuid" -> "00000000-0000-4000-8000-000000000001";
            case "localdate" -> "2024-01-01";
            case "localdatetime" -> "2024-01-01T00:00:00";
            case "localtime" -> "12:00:00";
            case "instant", "offsetdatetime", "zoneddatetime", "date" -> "2024-01-01T00:00:00Z";
            case "duration" -> "PT1M";
            case "yearmonth" -> "2024-01";
            case "year" -> "2024";
            default -> identifier ? "1" : "test";
        };
    }

    /** A sample as a JSON value; unknown objects are {@code {}} when required and {@code null} otherwise. */
    static String json(String type, boolean required) {
        String written = type == null ? "" : type.strip();
        if (written.endsWith("[]") || written.endsWith("...")) {
            return "[]";
        }
        String t = base(written);
        if (INTEGERS.contains(t) || DECIMALS.contains(t)) {
            return "1";
        }
        if (COLLECTIONS.contains(t)) {
            return "[]";
        }
        if (MAPS.contains(t)) {
            return "{}";
        }
        return switch (t) {
            case "boolean" -> "true";
            case "string", "charsequence", "char", "character", "uuid", "localdate", "localdatetime", "localtime",
                    "instant", "offsetdatetime", "zoneddatetime", "date", "duration", "yearmonth" -> quote(text(written, false));
            case "year" -> "2024";
            case "object", "jsonnode" -> "{}";
            default -> required ? "{}" : "null";
        };
    }

    /** Lower-case simple name, unwrapping Optional and dropping type arguments and package. */
    static String base(String type) {
        String t = type == null ? "" : type.strip();
        if (t.startsWith("Optional<") || t.startsWith("java.util.Optional<")) {
            int open = t.indexOf('<');
            int close = t.lastIndexOf('>');
            if (close > open) {
                return base(t.substring(open + 1, close));
            }
        }
        int generic = t.indexOf('<');
        if (generic >= 0) {
            t = t.substring(0, generic);
        }
        t = t.substring(t.lastIndexOf('.') + 1).strip();
        return t.toLowerCase(Locale.ROOT);
    }

    static String quote(String s) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
