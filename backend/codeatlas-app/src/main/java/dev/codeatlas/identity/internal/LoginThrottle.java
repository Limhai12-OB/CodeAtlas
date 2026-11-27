package dev.codeatlas.identity.internal;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import dev.codeatlas.shared.error.ApiException;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Brute-force protection (M9 security review): failed logins are counted per account and per client address
 * in a fixed window; once a limit is reached, further attempts are refused with 429 until the window ends,
 * whether or not the password is right. Registrations are limited per address. In memory: limits are per
 * application instance, which matches the single-instance deployment.
 */
@Component
public class LoginThrottle {

    private final IdentityProperties.Throttle limits;
    private final Cache<String, AtomicInteger> failures;
    private final Cache<String, AtomicInteger> registrations;

    LoginThrottle(IdentityProperties properties) {
        this.limits = properties.throttle();
        this.failures = Caffeine.newBuilder().expireAfterWrite(limits.window()).maximumSize(100_000).build();
        this.registrations = Caffeine.newBuilder().expireAfterWrite(Duration.ofHours(1)).maximumSize(100_000).build();
    }

    public void checkLogin(String email, String address) {
        if (count(failures, account(email)) >= limits.failuresPerAccount()
                || count(failures, "ip:" + address) >= limits.failuresPerAddress()) {
            throw tooMany("Too many failed sign-in attempts. Try again in " + limits.window().toMinutes() + " minutes.");
        }
    }

    public void loginFailed(String email, String address) {
        failures.get(account(email), k -> new AtomicInteger()).incrementAndGet();
        failures.get("ip:" + address, k -> new AtomicInteger()).incrementAndGet();
    }

    /** A successful login clears the account's counter (not the address's: one address may try many accounts). */
    public void loginSucceeded(String email) {
        failures.invalidate(account(email));
    }

    public void checkRegistration(String address) {
        if (registrations.get("ip:" + address, k -> new AtomicInteger()).incrementAndGet() > limits.registrationsPerAddressPerHour()) {
            throw tooMany("Too many accounts created from this address. Try again later.");
        }
    }

    private static int count(Cache<String, AtomicInteger> cache, String key) {
        AtomicInteger n = cache.getIfPresent(key);
        return n == null ? 0 : n.get();
    }

    private static String account(String email) {
        return "account:" + (email == null ? "" : email.strip().toLowerCase(Locale.ROOT));
    }

    private static ApiException tooMany(String message) {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "too-many-attempts", message);
    }
}
