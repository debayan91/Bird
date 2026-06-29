package dev.debayan.auth.service;

import dev.debayan.auth.entity.User;
import dev.debayan.auth.exception.JwtGenerationException;
import io.jsonwebtoken.Jwts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;

@Service
public class TokenService {

    private static final Logger log = LoggerFactory.getLogger(TokenService.class);

    private final PrivateKey privateKey;
    private final PublicKey publicKey;
    private final long jwtExpirationMs;
    private final long refreshExpirationMs;
    private final SecureRandom secureRandom = new SecureRandom();

    public TokenService(
            @Value("${jwt.private-key-path:}") String privateKeyPath,
            @Value("${jwt.private-key-content:}") String privateKeyPem,
            @Value("${jwt.public-key-path:}") String publicKeyPath,
            @Value("${jwt.public-key-content:}") String publicKeyPem,
            @Value("${jwt.expiration-ms}") long jwtExpirationMs,
            @Value("${jwt.refresh-expiration-ms}") long refreshExpirationMs) {
        this.jwtExpirationMs = jwtExpirationMs;
        this.refreshExpirationMs = refreshExpirationMs;

        try {
            String privateKeyContent = loadKeyContent(privateKeyPem, privateKeyPath);
            String publicKeyContent = loadKeyContent(publicKeyPem, publicKeyPath);

            if (privateKeyContent.isBlank() || publicKeyContent.isBlank()) {
                throw new IllegalStateException("RSA keys must be provided via environment variables or file paths.");
            }

            this.privateKey = parsePrivateKey(privateKeyContent);
            this.publicKey = parsePublicKey(publicKeyContent);
            log.info("RSA keypair parsed successfully from configuration.");
        } catch (Exception e) {
            throw new IllegalStateException("Failed to parse configured RSA key pairs", e);
        }
    }

    private String loadKeyContent(String content, String path) throws java.io.IOException {
        if (content != null && !content.isBlank()) {
            return content;
        }
        if (path != null && !path.isBlank()) {
            return java.nio.file.Files.readString(java.nio.file.Path.of(path));
        }
        return "";
    }

    public String generateAccessToken(User user) {
        try {
            Instant now = Instant.now();
            Instant expiry = now.plusMillis(jwtExpirationMs);

            return Jwts.builder()
                    .id(UUID.randomUUID().toString())
                    .subject(user.getId().toString())
                    .claim("userId", user.getId().toString())
                    .claim("email", user.getEmail())
                    .claim("roles", List.of("ROLE_USER"))
                    .issuedAt(Date.from(now))
                    .expiration(Date.from(expiry))
                    .signWith(privateKey, Jwts.SIG.RS256)
                    .compact();
        } catch (Exception e) {
            throw new JwtGenerationException("Failed to generate JWT access token", e);
        }
    }

    public String generateRefreshToken() {
        byte[] randomBytes = new byte[32];
        secureRandom.nextBytes(randomBytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
    }

    public RSAPublicKey getPublicKey() {
        return (RSAPublicKey) publicKey;
    }

    public long getJwtExpirationMs() {
        return jwtExpirationMs;
    }

    public long getRefreshExpirationMs() {
        return refreshExpirationMs;
    }

    private PrivateKey parsePrivateKey(String keyPem) throws Exception {
        String pem = keyPem.replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s", "");
        byte[] keyBytes = Base64.getDecoder().decode(pem);
        PKCS8EncodedKeySpec spec = new PKCS8EncodedKeySpec(keyBytes);
        KeyFactory kf = KeyFactory.getInstance("RSA");
        return kf.generatePrivate(spec);
    }

    private PublicKey parsePublicKey(String keyPem) throws Exception {
        String pem = keyPem.replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s", "");
        byte[] keyBytes = Base64.getDecoder().decode(pem);
        X509EncodedKeySpec spec = new X509EncodedKeySpec(keyBytes);
        KeyFactory kf = KeyFactory.getInstance("RSA");
        return kf.generatePublic(spec);
    }
}
