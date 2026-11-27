package dev.codeatlas.engine.java;

import java.util.List;

/**
 * Stable node keys (decision #9). They depend only on names in the source, never on database ids or
 * traversal order, so the same code yields the same keys in every snapshot.
 */
final class Keys {

    private Keys() {
    }

    static String module(String path) {
        return "module:" + (path.isEmpty() ? "." : path);
    }

    static String pkg(String fqn, String modulePath) {
        return "package:" + fqn + "@" + modulePath;
    }

    static String type(String fqn) {
        return "type:" + fqn;
    }

    static String method(String typeFqn, String name, List<String> params) {
        return "method:" + typeFqn + "#" + name + "(" + String.join(",", params) + ")";
    }

    static String constructor(String typeFqn, List<String> params) {
        return "ctor:" + typeFqn + "#<init>(" + String.join(",", params) + ")";
    }

    static String field(String typeFqn, String name) {
        return "field:" + typeFqn + "#" + name;
    }

    static String external(String fqn) {
        return "external:" + fqn;
    }
}
