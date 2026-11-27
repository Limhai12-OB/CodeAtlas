package dev.codeatlas.identity.internal;

import dev.codeatlas.identity.api.AuthenticatedUser;
import dev.codeatlas.shared.error.ApiException;
import java.time.Clock;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RegistrationService {

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final IdentityProperties properties;
    private final Clock clock;

    RegistrationService(UserRepository users, PasswordEncoder passwordEncoder, IdentityProperties properties,
            Clock clock) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional
    public AuthenticatedUser register(String email, String password, String displayName) {
        if (!properties.registrationEnabled()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "registration-disabled", "Self-registration is disabled");
        }
        String normalized = EmailNormalizer.normalize(email);
        if (users.existsByEmail(normalized)) {
            throw emailTaken();
        }
        UserEntity user = new UserEntity(UUID.randomUUID(), normalized, displayName.trim(),
                passwordEncoder.encode(password), clock.instant());
        try {
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException race) {
            throw emailTaken();
        }
        return new AuthenticatedUser(user.getId(), user.getEmail(), user.getDisplayName(), null);
    }

    private static ApiException emailTaken() {
        return new ApiException(HttpStatus.CONFLICT, "email-taken", "An account with this email already exists");
    }
}
