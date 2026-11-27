package dev.codeatlas.identity.web;

import dev.codeatlas.identity.api.AuthenticatedUser;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;

final class AuthDtos {

    private AuthDtos() {
    }

    record RegisterRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(min = 10, max = 128) String password,
            @NotBlank @Size(max = 100) String displayName) {
    }

    record LoginRequest(
            @NotBlank @Size(max = 254) String email,
            @NotBlank @Size(max = 128) String password) {
    }

    record UserResponse(UUID id, String email, String displayName) {
        static UserResponse of(AuthenticatedUser user) {
            return new UserResponse(user.id(), user.email(), user.displayName());
        }
    }

    record CsrfResponse(String headerName, String token) {
    }
}
