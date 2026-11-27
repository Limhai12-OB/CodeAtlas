package dev.codeatlas.identity.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "codeatlas.auth")
record IdentityProperties(boolean registrationEnabled) {
}
