package dev.debayan.auth.service;

import dev.debayan.auth.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;

class TokenServiceTest {

    private TokenService tokenService;

    @BeforeEach
    void setUp() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair kp = kpg.generateKeyPair();
        String privateKeyContent = Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded());
        String publicKeyContent = Base64.getEncoder().encodeToString(kp.getPublic().getEncoded());

        tokenService = new TokenService(
            null, privateKeyContent,
            null, publicKeyContent,
            900000, 604800000
        );
    }

    @Test
    void testGenerateAccessTokenAndClaims() {
        User user = new User("sub123", "user@test.com", "Test User", "https://avatar");
        user.setId(UUID.randomUUID());
        String token = tokenService.generateAccessToken(user);
        assertNotNull(token);
        assertTrue(token.split("\\.").length == 3);
        assertNotNull(tokenService.getPublicKey());
    }

    @Test
    void testGenerateRefreshToken() {
        String refreshToken = tokenService.generateRefreshToken();
        assertNotNull(refreshToken);
        assertFalse(refreshToken.isEmpty());
    }
}
