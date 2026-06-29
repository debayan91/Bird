package dev.debayan.auth.service;

import dev.debayan.auth.dto.*;
import dev.debayan.auth.entity.Session;
import dev.debayan.auth.entity.User;
import dev.debayan.auth.exception.InvalidGoogleTokenException;
import dev.debayan.auth.repository.SessionRepository;
import dev.debayan.auth.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AuthServiceTest {

    private AuthService authService;

    @Mock
    private GoogleTokenVerifierService googleTokenVerifierService;
    @Mock
    private UserRepository userRepository;
    @Mock
    private SessionRepository sessionRepository;
    @Mock
    private TokenService tokenService;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        authService = new AuthService(googleTokenVerifierService, userRepository, sessionRepository, tokenService);
    }

    @Test
    void testGoogleLoginNewUser() {
        GoogleUserInfo googleUserInfo = new GoogleUserInfo("sub123", "user@test.com", "Test User", "https://avatar");
        when(googleTokenVerifierService.verify("token123")).thenReturn(googleUserInfo);
        when(userRepository.findByGoogleSubjectId("sub123")).thenReturn(Optional.empty());

        User user = new User("sub123", "user@test.com", "Test User", "https://avatar");
        user.setId(UUID.randomUUID());
        when(userRepository.save(any(User.class))).thenReturn(user);

        when(tokenService.generateAccessToken(any(User.class))).thenReturn("access_token");
        when(tokenService.generateRefreshToken()).thenReturn("refresh_token");
        when(tokenService.getJwtExpirationMs()).thenReturn(900000L);
        when(tokenService.getRefreshExpirationMs()).thenReturn(604800000L);

        GoogleLoginResponse response = authService.googleLogin("token123", "127.0.0.1", "Mozilla/5.0");

        assertNotNull(response);
        assertEquals("access_token", response.accessToken());
        assertEquals("refresh_token", response.refreshToken());
        verify(userRepository, times(1)).save(any(User.class));
        verify(sessionRepository, times(1)).save(any(Session.class));
    }

    @Test
    void testRefreshInvalidToken() {
        when(sessionRepository.findByRefreshTokenHash(anyString())).thenReturn(Optional.empty());
        assertThrows(InvalidGoogleTokenException.class, () -> authService.refresh("invalid_refresh", "127.0.0.1", "Mozilla/5.0"));
    }
}
