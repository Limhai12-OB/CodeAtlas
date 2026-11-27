package dev.codeatlas.identity.internal;

import dev.codeatlas.identity.api.AuthenticatedUser;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class DbUserDetailsService implements UserDetailsService {

    private final UserRepository users;

    DbUserDetailsService(UserRepository users) {
        this.users = users;
    }

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String username) {
        return users.findByEmail(EmailNormalizer.normalize(username))
                .filter(u -> u.getPasswordHash() != null)
                .map(u -> new AuthenticatedUser(u.getId(), u.getEmail(), u.getDisplayName(), u.getPasswordHash()))
                .orElseThrow(() -> new UsernameNotFoundException("unknown user"));
    }
}
