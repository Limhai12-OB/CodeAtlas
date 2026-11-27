package dev.codeatlas.identity.web;

import dev.codeatlas.identity.internal.LoginThrottle;
import org.springframework.security.core.AuthenticationException;

import dev.codeatlas.identity.api.AuthenticatedUser;
import dev.codeatlas.identity.internal.RegistrationService;
import dev.codeatlas.identity.web.AuthDtos.CsrfResponse;
import dev.codeatlas.identity.web.AuthDtos.LoginRequest;
import dev.codeatlas.identity.web.AuthDtos.RegisterRequest;
import dev.codeatlas.identity.web.AuthDtos.UserResponse;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

    private final RegistrationService registrationService;
    private final AuthenticationManager authenticationManager;
    private final SecurityContextRepository securityContextRepository;
    private final CsrfTokenRepository csrfTokenRepository;
    private final LoginThrottle throttle;
    private final SecurityContextHolderStrategy contextHolder = SecurityContextHolder.getContextHolderStrategy();

    AuthController(RegistrationService registrationService, AuthenticationManager authenticationManager,
            SecurityContextRepository securityContextRepository, CsrfTokenRepository csrfTokenRepository,
            LoginThrottle throttle) {
        this.throttle = throttle;
        this.registrationService = registrationService;
        this.authenticationManager = authenticationManager;
        this.securityContextRepository = securityContextRepository;
        this.csrfTokenRepository = csrfTokenRepository;
    }

    /** Returns the CSRF token for this session. Calling it creates the session if needed. */
    @GetMapping("/csrf")
    CsrfResponse csrf(@Parameter(hidden = true) CsrfToken token) {
        return new CsrfResponse(token.getHeaderName(), token.getToken());
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    UserResponse register(@Valid @RequestBody RegisterRequest request, HttpServletRequest httpRequest) {
        throttle.checkRegistration(httpRequest.getRemoteAddr());
        return UserResponse.of(registrationService.register(request.email(), request.password(), request.displayName()));
    }

    /**
     * Authenticates and binds the user to the session. The session id is rotated (fixation defence)
     * and the CSRF token is invalidated, so the client must fetch a fresh one afterwards.
     */
    @PostMapping("/login")
    UserResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        String address = httpRequest.getRemoteAddr();
        throttle.checkLogin(request.email(), address);
        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(request.email(), request.password()));
        } catch (AuthenticationException e) {
            throttle.loginFailed(request.email(), address);
            throw e;
        }
        throttle.loginSucceeded(request.email());

        httpRequest.getSession(true);
        httpRequest.changeSessionId();

        SecurityContext context = contextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        contextHolder.setContext(context);
        securityContextRepository.saveContext(context, httpRequest, httpResponse);
        csrfTokenRepository.saveToken(null, httpRequest, httpResponse);

        return UserResponse.of((AuthenticatedUser) authentication.getPrincipal());
    }

    @GetMapping("/me")
    UserResponse me(@AuthenticationPrincipal AuthenticatedUser user) {
        return UserResponse.of(user);
    }
}
