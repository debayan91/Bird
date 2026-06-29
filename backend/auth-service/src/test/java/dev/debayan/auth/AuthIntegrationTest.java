package dev.debayan.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.debayan.auth.dto.*;
import dev.debayan.auth.entity.Session;
import dev.debayan.auth.entity.User;
import dev.debayan.auth.repository.SessionRepository;
import dev.debayan.auth.repository.UserRepository;
import dev.debayan.auth.service.GoogleTokenVerifierService;
import dev.debayan.auth.service.TokenService;
import dev.debayan.auth.exception.*;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public class AuthIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private SessionRepository sessionRepository;

    @Autowired
    private TokenService tokenService;

    @MockitoBean
    private GoogleTokenVerifierService googleTokenVerifierService;

    @BeforeEach
    void setUp() {
        sessionRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void testFullAuthFlow() throws Exception {
        // --- Phase 4 - Google Authentication ---
        String googleIdToken = "valid-google-id-token";
        GoogleUserInfo googleUserInfo = new GoogleUserInfo(
                "google-sub-123",
                "user@example.com",
                "Jane Doe",
                "https://avatar.url/jane.png"
        );

        when(googleTokenVerifierService.verify(googleIdToken)).thenReturn(googleUserInfo);

        GoogleLoginRequest loginRequest = new GoogleLoginRequest(googleIdToken);

        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(loginRequest))
                        .header("User-Agent", "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                        .header("X-Forwarded-For", "1.2.3.4"))
                .andExpect(status().isOk())
                .andReturn();

        String responseBody = loginResult.getResponse().getContentAsString();
        GoogleLoginResponse loginResponse = objectMapper.readValue(responseBody, GoogleLoginResponse.class);

        assertNotNull(loginResponse.accessToken());
        assertNotNull(loginResponse.refreshToken());
        assertTrue(loginResponse.expiresIn() > 0);
        assertEquals("user@example.com", loginResponse.user().email());
        assertEquals("Jane Doe", loginResponse.user().displayName());
        assertEquals("https://avatar.url/jane.png", loginResponse.user().avatarUrl());
        assertTrue(loginResponse.user().isActive());

        // Verify database state: 1 user, 1 session
        List<User> users = userRepository.findAll();
        assertEquals(1, users.size());
        User createdUser = users.get(0);
        assertEquals("google-sub-123", createdUser.getGoogleSubjectId());

        List<Session> sessions = sessionRepository.findAll();
        assertEquals(1, sessions.size());
        Session createdSession = sessions.get(0);
        assertEquals(createdUser.getId(), createdSession.getUser().getId());
        assertEquals("1.2.3.4", createdSession.getIpAddress());
        assertEquals("macOS", createdSession.getOs());
        assertEquals("Chrome", createdSession.getBrowser()); // Parsed device metadata
        assertNull(createdSession.getRevokedAt());

        // --- Phase 5 - Existing User Login ---
        // Profile update simulation (different name/avatar on next login)
        GoogleUserInfo updatedGoogleUserInfo = new GoogleUserInfo(
                "google-sub-123",
                "user@example.com",
                "Jane Smith",
                "https://avatar.url/jane_updated.png"
        );
        when(googleTokenVerifierService.verify("second-token")).thenReturn(updatedGoogleUserInfo);

        GoogleLoginRequest secondLoginRequest = new GoogleLoginRequest("second-token");
        MvcResult secondLoginResult = mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(secondLoginRequest)))
                .andExpect(status().isOk())
                .andReturn();

        GoogleLoginResponse secondLoginResponse = objectMapper.readValue(
                secondLoginResult.getResponse().getContentAsString(),
                GoogleLoginResponse.class
        );

        // No duplicate user should exist, profile must be updated
        List<User> usersAfterSecondLogin = userRepository.findAll();
        assertEquals(1, usersAfterSecondLogin.size());
        User updatedUser = usersAfterSecondLogin.get(0);
        assertEquals("Jane Smith", updatedUser.getDisplayName());
        assertEquals("https://avatar.url/jane_updated.png", updatedUser.getAvatarUrl());

        // A new session must have been created (total sessions = 2)
        assertEquals(2, sessionRepository.count());

        // --- Phase 6 - JWT Verification ---
        String accessToken = secondLoginResponse.accessToken();
        // Decode the JWT using TokenService's public key
        Claims claims = Jwts.parser()
                .verifyWith(tokenService.getPublicKey())
                .build()
                .parseSignedClaims(accessToken)
                .getPayload();

        assertEquals(updatedUser.getId().toString(), claims.getSubject());
        assertEquals(updatedUser.getId().toString(), claims.get("userId"));
        assertEquals("user@example.com", claims.get("email"));
        assertNotNull(claims.get("roles"));
        assertNotNull(claims.getIssuedAt());
        assertNotNull(claims.getExpiration());
        assertNotNull(claims.getId());

        // Verify expiry is approximately correct (900 seconds / 15 minutes)
        long diffSeconds = claims.getExpiration().getTime() - claims.getIssuedAt().getTime();
        assertEquals(900000L, diffSeconds);

        // --- Phase 7 - Protected Endpoints ---
        // Without Authorization Header
        mockMvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized());

        // With valid JWT
        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("user@example.com"))
                .andExpect(jsonPath("$.displayName").value("Jane Smith"));

        // --- Phase 8 - Refresh Token Rotation ---
        String refreshToken = secondLoginResponse.refreshToken();
        TokenRefreshRequest refreshRequest = new TokenRefreshRequest(refreshToken);

        MvcResult refreshResult = mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(refreshRequest)))
                .andExpect(status().isOk())
                .andReturn();

        GoogleLoginResponse rotatedResponse = objectMapper.readValue(
                refreshResult.getResponse().getContentAsString(),
                GoogleLoginResponse.class
        );

        assertNotNull(rotatedResponse.accessToken());
        assertNotNull(rotatedResponse.refreshToken());
        assertNotEquals(refreshToken, rotatedResponse.refreshToken());

        // Ensure old session is revoked and a new session is created (total sessions = 3)
        assertEquals(3, sessionRepository.count());

        // Attempt using old refresh token again (Replay attack detection)
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(refreshRequest)))
                .andExpect(status().isUnauthorized());

        // Replay attack must trigger cascading revocation of all active sessions for this user
        List<Session> allSessions = sessionRepository.findAll();
        for (Session s : allSessions) {
            assertNotNull(s.getRevokedAt(), "Session " + s.getId() + " was not revoked!");
        }

        // --- Phase 9 - Logout ---
        // Log in again to get fresh session
        when(googleTokenVerifierService.verify("logout-test-token")).thenReturn(updatedGoogleUserInfo);
        MvcResult logoutLoginResult = mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GoogleLoginRequest("logout-test-token"))))
                .andExpect(status().isOk())
                .andReturn();

        GoogleLoginResponse logoutLoginResponse = objectMapper.readValue(
                logoutLoginResult.getResponse().getContentAsString(),
                GoogleLoginResponse.class
        );
        String activeRefresh = logoutLoginResponse.refreshToken();

        // Perform logout
        LogoutRequest logoutRequest = new LogoutRequest(activeRefresh);
        mockMvc.perform(post("/api/v1/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(logoutRequest)))
                .andExpect(status().isNoContent());

        // Refresh token should be unusable
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new TokenRefreshRequest(activeRefresh))))
                .andExpect(status().isUnauthorized());

        // --- Phase 10 - Logout All ---
        // Login again to get two sessions
        when(googleTokenVerifierService.verify("logout-all-token")).thenReturn(updatedGoogleUserInfo);
        MvcResult laLoginResult = mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GoogleLoginRequest("logout-all-token"))))
                .andExpect(status().isOk())
                .andReturn();

        GoogleLoginResponse laResponse = objectMapper.readValue(
                laLoginResult.getResponse().getContentAsString(),
                GoogleLoginResponse.class
        );

        // Perform logout-all
        mockMvc.perform(post("/api/v1/auth/logout-all")
                        .header("Authorization", "Bearer " + laResponse.accessToken()))
                .andExpect(status().isNoContent());

        // Verify that absolutely no refresh token remains usable
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new TokenRefreshRequest(laResponse.refreshToken()))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void testSecurityConstraints() throws Exception {
        // 1. Invalid Google token
        when(googleTokenVerifierService.verify("invalid-token")).thenThrow(new InvalidGoogleTokenException("Invalid Google ID token"));
        mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GoogleLoginRequest("invalid-token"))))
                .andExpect(status().isUnauthorized());

        // 2. Malformed JWT
        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer malformed.jwt.here"))
                .andExpect(status().isUnauthorized());

        // 3. Random JWT
        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized());

        // 4. Disabled user
        GoogleUserInfo googleUserInfo = new GoogleUserInfo(
                "google-sub-disabled",
                "disabled@example.com",
                "Disabled User",
                "https://avatar.url/disabled.png"
        );
        when(googleTokenVerifierService.verify("disabled-token")).thenReturn(googleUserInfo);

        mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GoogleLoginRequest("disabled-token"))))
                .andExpect(status().isOk());

        // Disable user in DB
        User user = userRepository.findByGoogleSubjectId("google-sub-disabled").orElseThrow();
        user.setActive(false);
        userRepository.save(user);

        // Try logging in again
        mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GoogleLoginRequest("disabled-token"))))
                .andExpect(status().isForbidden());

        // 5. Expired JWT
        java.security.PrivateKey privateKey;
        try {
            java.lang.reflect.Field field = TokenService.class.getDeclaredField("privateKey");
            field.setAccessible(true);
            privateKey = (java.security.PrivateKey) field.get(tokenService);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

        String expiredJwt = Jwts.builder()
                .id(UUID.randomUUID().toString())
                .subject(user.getId().toString())
                .issuedAt(java.util.Date.from(Instant.now().minusSeconds(1000)))
                .expiration(java.util.Date.from(Instant.now().minusSeconds(500)))
                .signWith(privateKey, Jwts.SIG.RS256)
                .compact();

        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + expiredJwt))
                .andExpect(status().isUnauthorized());

        // 6. Expired Refresh Token
        User activeUser = new User("google-sub-exp", "exp@example.com", "Exp User", "avatar");
        userRepository.save(activeUser);

        java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
        byte[] hashBytes = digest.digest("expired_raw_token".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : hashBytes) {
            sb.append(String.format("%02x", b));
        }
        String hashedExpiredToken = sb.toString();

        Session expiredSession = new Session(
                activeUser,
                hashedExpiredToken,
                "Desktop",
                "Chrome",
                "macOS",
                "1.2.3.4",
                Instant.now().minusSeconds(10)
        );
        sessionRepository.save(expiredSession);

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new TokenRefreshRequest("expired_raw_token"))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void testRateLimiting() throws Exception {
        // Spam POST /api/v1/auth/google
        GoogleLoginRequest request = new GoogleLoginRequest("some-token");

        // The RateLimiter has limit 10 requests per minute
        for (int i = 0; i < 10; i++) {
            mockMvc.perform(post("/api/v1/auth/google")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(request))
                    .header("X-Forwarded-For", "9.9.9.9"));
        }

        // The 11th request must be rate limited
        mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request))
                        .header("X-Forwarded-For", "9.9.9.9"))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void testDatabaseConstraints() {
        // Cascade delete check
        User user = new User("cascade-google-id", "cascade@example.com", "Cascade User", "avatar");
        userRepository.save(user);

        Session session1 = new Session(user, "hash1", "Desktop", "Chrome", "macOS", "1.2.3.4", Instant.now().plusSeconds(3600));
        Session session2 = new Session(user, "hash2", "Desktop", "Chrome", "macOS", "1.2.3.4", Instant.now().plusSeconds(3600));
        sessionRepository.saveAll(List.of(session1, session2));

        assertEquals(2, sessionRepository.findByUserIdAndRevokedAtIsNull(user.getId()).size());

        // Delete user
        userRepository.delete(user);

        // Sessions must be cascade deleted automatically by the database constraint
        assertEquals(0, sessionRepository.findByUserIdAndRevokedAtIsNull(user.getId()).size());

        // Optimistic locking check
        User optUser = new User("opt-google-id", "opt@example.com", "Opt User", "avatar");
        userRepository.save(optUser);

        User optUserV1 = userRepository.findById(optUser.getId()).orElseThrow();
        User optUserV2 = userRepository.findById(optUser.getId()).orElseThrow();

        optUserV1.setDisplayName("Name 1");
        userRepository.save(optUserV1);

        optUserV2.setDisplayName("Name 2");
        assertThrows(org.springframework.orm.ObjectOptimisticLockingFailureException.class, () -> {
            userRepository.save(optUserV2);
        });
    }
}
