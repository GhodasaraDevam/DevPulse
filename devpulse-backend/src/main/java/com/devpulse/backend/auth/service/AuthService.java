package com.devpulse.backend.auth.service;

import com.devpulse.backend.auth.dto.AuthResponse;
import com.devpulse.backend.auth.dto.LoginRequest;
import com.devpulse.backend.auth.dto.RegisterRequest;
import com.devpulse.backend.auth.dto.UserSummaryResponse;
import com.devpulse.backend.auth.entity.RefreshToken;
import com.devpulse.backend.auth.repository.RefreshTokenRepository;
import com.devpulse.backend.auth.security.AuthProperties;
import com.devpulse.backend.auth.security.TokenService;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Implements registration, login, refresh-token rotation/reuse detection, and logout.
 */
@Service
public class AuthService {

    private static final String TOKEN_TYPE_BEARER = "Bearer";

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthenticationManager authenticationManager;
    private final TokenService tokenService;
    private final AuthProperties authProperties;

    public AuthService(
            UserRepository userRepository,
            RefreshTokenRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder,
            AuthenticationManager authenticationManager,
            TokenService tokenService,
            AuthProperties authProperties
    ) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.authenticationManager = authenticationManager;
        this.tokenService = tokenService;
        this.authProperties = authProperties;
    }

    public record AuthResult(AuthResponse response, String rawRefreshToken) {
    }

    @Transactional
    public AuthResult register(RegisterRequest request) {
        String normalizedEmail = normalizeEmail(request.email());
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new DuplicateEmailException("An account with this email already exists");
        }

        String passwordHash = passwordEncoder.encode(request.password());
        User user = new User(request.fullName().trim(), normalizedEmail, passwordHash);
        User savedUser = userRepository.save(user);

        return issueSession(savedUser, UUID.randomUUID());
    }

    @Transactional
    public AuthResult login(LoginRequest request) {
        String normalizedEmail = normalizeEmail(request.email());
        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(normalizedEmail, request.password())
            );
        } catch (AuthenticationException ex) {
            throw new InvalidCredentialsException("Invalid email or password");
        }

        UUID userId = UUID.fromString(authentication.getName());
        User user = userRepository.findById(userId)
                .filter(User::isActive)
                .orElseThrow(() -> new InvalidCredentialsException("Invalid email or password"));

        return issueSession(user, UUID.randomUUID());
    }

    @Transactional(noRollbackFor = InvalidRefreshTokenException.class)
    public AuthResult refresh(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw new InvalidRefreshTokenException("Invalid or expired refresh token");
        }

        String tokenHash = tokenService.hashRefreshToken(rawRefreshToken);
        RefreshToken existing = refreshTokenRepository.findByTokenHashForUpdate(tokenHash)
                .orElseThrow(() -> new InvalidRefreshTokenException("Invalid or expired refresh token"));

        Instant now = Instant.now();

        // Reuse detection: presenting an already-revoked token compromises the entire family
        if (existing.isRevoked()) {
            refreshTokenRepository.revokeAllActiveByFamilyId(existing.getFamilyId(), now);
            throw new InvalidRefreshTokenException("Invalid or expired refresh token");
        }

        if (existing.isExpired(now)) {
            existing.setRevokedAt(now);
            refreshTokenRepository.save(existing);
            throw new InvalidRefreshTokenException("Invalid or expired refresh token");
        }

        User user = existing.getUser();
        if (!user.isActive()) {
            refreshTokenRepository.revokeAllActiveByFamilyId(existing.getFamilyId(), now);
            throw new InvalidRefreshTokenException("Invalid or expired refresh token");
        }

        AuthResult rotated = issueSession(user, existing.getFamilyId());
        String newTokenHash = tokenService.hashRefreshToken(rotated.rawRefreshToken());
        RefreshToken replacement = refreshTokenRepository.findByTokenHash(newTokenHash)
                .orElseThrow(() -> new IllegalStateException("Rotated refresh token was not persisted"));

        existing.setRevokedAt(now);
        existing.setReplacedByTokenId(replacement.getId());
        refreshTokenRepository.save(existing);

        return rotated;
    }

    @Transactional
    public void logout(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return;
        }
        String tokenHash = tokenService.hashRefreshToken(rawRefreshToken);
        refreshTokenRepository.findByTokenHash(tokenHash)
                .ifPresent(token -> refreshTokenRepository.revokeAllActiveByFamilyId(token.getFamilyId(), Instant.now()));
    }

    @Transactional(readOnly = true)
    public UserSummaryResponse getCurrentUser(UUID userId) {
        User user = userRepository.findById(userId)
                .filter(User::isActive)
                .orElseThrow(() -> new InvalidCredentialsException("Authentication required"));
        return new UserSummaryResponse(user.getId(), user.getFullName(), user.getEmail());
    }

    private AuthResult issueSession(User user, UUID familyId) {
        String accessToken = tokenService.generateAccessToken(user);
        String rawRefreshToken = tokenService.generateRawRefreshToken();
        String refreshTokenHash = tokenService.hashRefreshToken(rawRefreshToken);

        Instant expiresAt = Instant.now().plusSeconds(authProperties.getRefreshToken().getExpirationSeconds());
        RefreshToken refreshToken = new RefreshToken(user, refreshTokenHash, familyId, expiresAt);
        refreshTokenRepository.save(refreshToken);

        AuthResponse response = new AuthResponse(
                accessToken,
                TOKEN_TYPE_BEARER,
                authProperties.getJwt().getAccessTokenExpirationSeconds(),
                new UserSummaryResponse(user.getId(), user.getFullName(), user.getEmail())
        );
        return new AuthResult(response, rawRefreshToken);
    }

    private String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
