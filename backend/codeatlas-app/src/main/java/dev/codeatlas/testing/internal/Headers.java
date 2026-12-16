package dev.codeatlas.testing.internal;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Rules for headers the test client sends: RFC 9110 names, no line breaks, nothing the client must control. */
final class Headers {

    static final int MAX_NAME = 100;
    static final int MAX_VALUE = 8192;

    private static final Pattern TOKEN = Pattern.compile("[!#$%&'*+.^_`|~0-9A-Za-z-]+");

    /** Set by the HTTP client itself, or would change where or how the request is sent. */
    private static final Set<String> RESERVED = Set.of("host", "connection", "content-length", "expect", "upgrade",
            "transfer-encoding", "te", "trailer", "keep-alive", "proxy-authorization", "proxy-connection",
            "forwarded", "x-forwarded-for", "x-forwarded-host", "x-forwarded-proto", "x-forwarded-port", "via");

    private Headers() {
    }

    static boolean isAllowedName(String name) {
        return name != null && name.length() <= MAX_NAME && TOKEN.matcher(name).matches()
                && !RESERVED.contains(name.toLowerCase(Locale.ROOT));
    }

    static boolean isAllowedValue(String value) {
        if (value == null || value.isEmpty() || value.length() > MAX_VALUE) {
            return false;
        }
        for (char c : value.toCharArray()) {
            if (c == '\r' || c == '\n' || c == 0 || (c < 0x20 && c != '\t') || c == 0x7f) {
                return false;
            }
        }
        return true;
    }
}
