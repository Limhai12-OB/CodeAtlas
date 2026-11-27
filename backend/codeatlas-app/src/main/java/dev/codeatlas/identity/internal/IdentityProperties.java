package dev.codeatlas.identity.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param throttle brute-force limits for sign-in and registration
 */
@ConfigurationProperties(prefix = "codeatlas.auth")
record IdentityProperties(boolean registrationEnabled, Throttle throttle) {

    /**
     * @param window                          how long failures count
     * @param failuresPerAccount              failed sign-ins per account within the window
     * @param failuresPerAddress              failed sign-ins per client address within the window
     * @param registrationsPerAddressPerHour  new accounts per client address per hour
     */
    record Throttle(java.time.Duration window, int failuresPerAccount, int failuresPerAddress,
            int registrationsPerAddressPerHour) {
    }
}
