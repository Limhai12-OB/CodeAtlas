/**
 * Endpoint tests: smoke requests generated from each endpoint's request shape and sent to a base URL the
 * operator allows ({@code codeatlas.testing.targets}). Users choose among those targets and never supply a URL,
 * so the server cannot be pointed at arbitrary hosts (SSRF). Reads endpoints through {@code dev.codeatlas.graph.api}.
 */
package dev.codeatlas.testing;
