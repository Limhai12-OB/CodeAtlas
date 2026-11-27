package dev.codeatlas.ingestion.api;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A validated {@code owner/name} GitHub repository. User input is never used as a URL to fetch:
 * only these two validated components are inserted into URLs we build ourselves (SSRF defence).
 */
public record GitHubRepositoryRef(String owner, String name) {

    private static final Pattern OWNER = Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})");
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9._-]{1,100}");
    private static final Pattern URL = Pattern.compile(
            "^https://(?:www\\.)?github\\.com/([^/?#]+)/([^/?#]+?)(?:\\.git)?/?$", Pattern.CASE_INSENSITIVE);
    /** Branch, tag or commit SHA: conservative character set, no traversal. */
    private static final Pattern REF = Pattern.compile("[A-Za-z0-9._/-]{1,200}");

    public GitHubRepositoryRef {
        if (!OWNER.matcher(owner).matches() || !NAME.matcher(name).matches() || name.equals(".") || name.equals("..")) {
            throw invalid();
        }
    }

    public static GitHubRepositoryRef parse(String url) {
        if (url == null) {
            throw invalid();
        }
        Matcher m = URL.matcher(url.trim());
        if (!m.matches()) {
            throw invalid();
        }
        return new GitHubRepositoryRef(m.group(1), m.group(2));
    }

    public String canonicalUrl() {
        return "https://github.com/" + owner + "/" + name;
    }

    public String fullName() {
        return owner + "/" + name;
    }

    public static String validateRef(String ref) {
        if (ref == null || !REF.matcher(ref).matches() || ref.contains("..") || ref.startsWith("/") || ref.endsWith("/")) {
            throw new IngestionException("invalid-ref", "Invalid branch, tag or commit name");
        }
        return ref;
    }

    private static IngestionException invalid() {
        return new IngestionException("invalid-repository-url",
                "Enter a GitHub repository URL like https://github.com/owner/repository");
    }
}
