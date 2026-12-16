package dev.codeatlas.testing.internal;

import dev.codeatlas.testing.api.TestingViews.Outcome;
import java.util.Locale;

/** Grades a response. Requests carry made-up values, so rejections of the sample are inconclusive, not failures. */
final class Classifier {

    record Verdict(Outcome outcome, String message) {
    }

    private Classifier() {
    }

    /**
     * @param contentType      the response's Content-Type, or null
     * @param produces         what the endpoint declares it produces, or null
     * @param hasPathVariables the URL contains sample values for path variables
     * @param location         the Location header of a redirect, or null
     * @param withAuth         the request carried the run's auth header: then 401 means the header was not accepted
     */
    static Verdict classify(int status, String contentType, String produces, boolean hasPathVariables, String location,
            boolean withAuth) {
        if (status >= 500) {
            return new Verdict(Outcome.FAILED, "Server error (" + status + ").");
        }
        if (status == 401) {
            return new Verdict(Outcome.NEEDS_AUTH, withAuth
                    ? "Rejected the auth header (401): check its scheme and that it has not expired."
                    : "Requires authentication (401). Add an auth header to test it.");
        }
        if (status == 403) {
            return new Verdict(Outcome.NEEDS_AUTH, withAuth
                    ? "Access denied (403): the credentials may lack permission, or it needs a CSRF token."
                    : "Access denied (403). It may need an auth header or a CSRF token.");
        }
        if (status == 404) {
            return hasPathVariables
                    ? new Verdict(Outcome.INCONCLUSIVE, "Not found (404) with sample path values: the record may not exist.")
                    : new Verdict(Outcome.WARNING, "Not found (404): the running app may not match this analysis.");
        }
        if (status == 405) {
            return new Verdict(Outcome.WARNING, "Method not allowed (405): the running app may not match this analysis.");
        }
        if (status == 429) {
            return new Verdict(Outcome.INCONCLUSIVE, "Rate limited (429).");
        }
        if (status >= 400) {
            return new Verdict(Outcome.INCONCLUSIVE, "Rejected the generated sample request (" + status + ").");
        }
        if (status >= 300) {
            if (location != null && location.toLowerCase(Locale.ROOT).matches(".*(login|signin|sign-in|auth).*")) {
                return new Verdict(Outcome.NEEDS_AUTH, "Redirects to a login page (" + status + ")"
                        + (withAuth ? ": the auth header was not accepted." : "."));
            }
            return new Verdict(Outcome.PASSED, "Redirect (" + status + ")" + (location == null ? "" : " to " + location)
                    + "; not followed.");
        }
        if (status >= 200) {
            if (status != 204 && produces != null && !produces.isBlank() && contentType != null && !matches(contentType, produces)) {
                return new Verdict(Outcome.WARNING, "Returned " + mediaType(contentType) + ", but the endpoint declares "
                        + produces + ".");
            }
            return new Verdict(Outcome.PASSED, "OK (" + status + ").");
        }
        return new Verdict(Outcome.INCONCLUSIVE, "Unexpected status " + status + ".");
    }

    /** The response type matches one of the declared types; {@code *} wildcards and parameters are respected. */
    static boolean matches(String contentType, String produces) {
        String actual = mediaType(contentType);
        for (String declared : produces.split(",")) {
            String d = mediaType(declared);
            if (d.equals(actual) || d.equals("*/*")) {
                return true;
            }
            int slash = d.indexOf('/');
            if (slash > 0 && d.endsWith("/*") && actual.startsWith(d.substring(0, slash + 1))) {
                return true;
            }
        }
        return false;
    }

    private static String mediaType(String header) {
        int semicolon = header.indexOf(';');
        return (semicolon >= 0 ? header.substring(0, semicolon) : header).strip().toLowerCase(Locale.ROOT);
    }
}
