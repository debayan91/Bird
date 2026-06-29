package dev.debayan.auth.repository;

import dev.debayan.auth.entity.Session;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SessionRepository extends JpaRepository<Session, UUID> {
    Optional<Session> findByRefreshTokenHash(String refreshTokenHash);
    java.util.List<Session> findByUserIdAndRevokedAtIsNull(UUID userId);
}
