package dev.debayan.auth.service;

import dev.debayan.auth.dto.GoogleLoginResponse;
import dev.debayan.auth.dto.GoogleUserInfo;
import dev.debayan.auth.dto.UserDto;
import dev.debayan.auth.entity.Session;
import dev.debayan.auth.entity.User;
import dev.debayan.auth.exception.InvalidGoogleTokenException;
import dev.debayan.auth.exception.SessionCreationException;
import dev.debayan.auth.exception.UserDisabledException;
import dev.debayan.auth.repository.SessionRepository;
import dev.debayan.auth.repository.UserRepository;
import dev.debayan.auth.util.UserAgentParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final GoogleTokenVerifierService googleTokenVerifierService;
    private final UserRepository userRepository;
    private final SessionRepository sessionRepository;
    private final TokenService tokenService;

    public AuthService(
            GoogleTokenVerifierService googleTokenVerifierService,
            UserRepository userRepository,
            SessionRepository sessionRepository,
            TokenService tokenService) {
        this.googleTokenVerifierService = googleTokenVerifierService;
        this.userRepository = userRepository;
        this.sessionRepository = sessionRepository;
        this.tokenService = tokenService;
    }

    @Transactional
    public GoogleLoginResponse googleLogin(String idToken, String ipAddress, String userAgent) {
        GoogleUserInfo userInfo = googleTokenVerifierService.verify(idToken);

        String googleSubjectId = userInfo.googleSubjectId();
        String email = userInfo.email();
        String displayName = userInfo.displayName();
        String avatarUrl = userInfo.avatarUrl();

        User user = userRepository.findByGoogleSubjectId(googleSubjectId)
                .map(existingUser -> {
                    boolean updated = false;
                    if (!email.equals(existingUser.getEmail())) {
                        existingUser.setEmail(email);
                        updated = true;
                    }
                    if (!displayName.equals(existingUser.getDisplayName())) {
                        existingUser.setDisplayName(displayName);
                        updated = true;
                    }
                    if (avatarUrl != null && !avatarUrl.equals(existingUser.getAvatarUrl())) {
                        existingUser.setAvatarUrl(avatarUrl);
                        updated = true;
                    }
                    return updated ? userRepository.save(existingUser) : existingUser;
                })
                .orElseGet(() -> {
                    User newUser = new User(googleSubjectId, email, displayName, avatarUrl);
                    return userRepository.save(newUser);
                });

        if (!user.isActive()) {
            throw new UserDisabledException("User account is deactivated");
        }

        String accessToken = tokenService.generateAccessToken(user);
        String refreshToken = tokenService.generateRefreshToken();
        String hashedRefreshToken = hashToken(refreshToken);

        String deviceName = UserAgentParser.getDeviceName(userAgent);
        String browser = UserAgentParser.getBrowser(userAgent);
        String os = UserAgentParser.getOS(userAgent);

        Instant expiresAt = Instant.now().plusMillis(tokenService.getRefreshExpirationMs());
        try {
            Session session = new Session(user, hashedRefreshToken, deviceName, browser, os, ipAddress, expiresAt);
            sessionRepository.save(session);
        } catch (Exception e) {
            throw new SessionCreationException("Failed to persist user session", e);
        }

        UserDto userDto = new UserDto(
                user.getId(),
                user.getEmail(),
                user.getDisplayName(),
                user.getAvatarUrl(),
                user.isActive()
        );

        long expiresIn = tokenService.getJwtExpirationMs() / 1000;
        return new GoogleLoginResponse(accessToken, refreshToken, expiresIn, userDto);
    }

    @Transactional(noRollbackFor = InvalidGoogleTokenException.class)
    public GoogleLoginResponse refresh(String refreshToken, String ipAddress, String userAgent) {
        String hashedToken = hashToken(refreshToken);
        Optional<Session> sessionOpt = sessionRepository.findByRefreshTokenHash(hashedToken);

        if (sessionOpt.isEmpty()) {
            throw new InvalidGoogleTokenException("Invalid refresh token");
        }

        Session session = sessionOpt.get();

        // Token Reuse Detection (Security Event)
        if (session.getRevokedAt() != null) {
            UUID userId = session.getUser().getId();
            log.warn("Revoked refresh token presented for user {}. Revoking all sessions immediately.", userId);
            List<Session> activeSessions = sessionRepository.findByUserIdAndRevokedAtIsNull(userId);
            for (Session s : activeSessions) {
                s.setRevokedAt(Instant.now());
            }
            sessionRepository.saveAll(activeSessions);
            throw new InvalidGoogleTokenException("Refresh token has already been used. Security alert triggered.");
        }

        // Expiration Check
        if (session.getExpiresAt().isBefore(Instant.now())) {
            throw new InvalidGoogleTokenException("Refresh token has expired");
        }

        User user = session.getUser();
        if (!user.isActive()) {
            throw new UserDisabledException("User account is deactivated");
        }

        // Invalidate current refresh token
        session.setRevokedAt(Instant.now());
        sessionRepository.save(session);

        // Generate new Access and Refresh tokens (Rotation)
        String newAccessToken = tokenService.generateAccessToken(user);
        String newRefreshToken = tokenService.generateRefreshToken();
        String hashedNewRefreshToken = hashToken(newRefreshToken);

        String deviceName = UserAgentParser.getDeviceName(userAgent);
        String browser = UserAgentParser.getBrowser(userAgent);
        String os = UserAgentParser.getOS(userAgent);

        Instant expiresAt = Instant.now().plusMillis(tokenService.getRefreshExpirationMs());
        try {
            Session newSession = new Session(user, hashedNewRefreshToken, deviceName, browser, os, ipAddress, expiresAt);
            sessionRepository.save(newSession);
        } catch (Exception e) {
            throw new SessionCreationException("Failed to persist rotated user session", e);
        }

        UserDto userDto = new UserDto(
                user.getId(),
                user.getEmail(),
                user.getDisplayName(),
                user.getAvatarUrl(),
                user.isActive()
        );

        long expiresIn = tokenService.getJwtExpirationMs() / 1000;
        return new GoogleLoginResponse(newAccessToken, newRefreshToken, expiresIn, userDto);
    }

    @Transactional
    public void logout(String refreshToken) {
        String hashedToken = hashToken(refreshToken);
        sessionRepository.findByRefreshTokenHash(hashedToken).ifPresent(session -> {
            session.setRevokedAt(Instant.now());
            sessionRepository.save(session);
        });
    }

    @Transactional
    public void logoutAll(UUID userId) {
        List<Session> activeSessions = sessionRepository.findByUserIdAndRevokedAtIsNull(userId);
        for (Session s : activeSessions) {
            s.setRevokedAt(Instant.now());
        }
        sessionRepository.saveAll(activeSessions);
    }

    public UserDto getUserById(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new InvalidGoogleTokenException("User not found"));
        if (!user.isActive()) {
            throw new UserDisabledException("User account is deactivated");
        }
        return new UserDto(
                user.getId(),
                user.getEmail(),
                user.getDisplayName(),
                user.getAvatarUrl(),
                user.isActive()
        );
    }

    private String hashToken(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashBytes = digest.digest(token.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hashBytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new SessionCreationException("Hashing algorithm SHA-256 not found", e);
        }
    }
}
