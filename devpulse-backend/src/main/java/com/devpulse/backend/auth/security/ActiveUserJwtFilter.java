package com.devpulse.backend.auth.security;

import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Verifies after JWT bearer authentication that the token subject is a valid UUID
 * belonging to an existing, active user account.
 */
public class ActiveUserJwtFilter extends OncePerRequestFilter {

    private final UserRepository userRepository;
    private final AuthenticationEntryPoint authenticationEntryPoint;

    public ActiveUserJwtFilter(UserRepository userRepository, AuthenticationEntryPoint authenticationEntryPoint) {
        this.userRepository = userRepository;
        this.authenticationEntryPoint = authenticationEntryPoint;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) {
            filterChain.doFilter(request, response);
            return;
        }

        UUID userId;
        try {
            String subject = jwt.getSubject();
            if (subject == null || subject.isBlank()) {
                rejectUnauthorized(request, response);
                return;
            }
            userId = UUID.fromString(subject);
        } catch (IllegalArgumentException ex) {
            rejectUnauthorized(request, response);
            return;
        }

        boolean activeUserExists = userRepository.findById(userId)
                .filter(User::isActive)
                .isPresent();
        if (!activeUserExists) {
            rejectUnauthorized(request, response);
            return;
        }

        filterChain.doFilter(request, response);
    }

    private void rejectUnauthorized(HttpServletRequest request, HttpServletResponse response)
            throws IOException, ServletException {
        SecurityContextHolder.clearContext();
        authenticationEntryPoint.commence(
                request,
                response,
                new InsufficientAuthenticationException("Authentication required")
        );
    }
}
