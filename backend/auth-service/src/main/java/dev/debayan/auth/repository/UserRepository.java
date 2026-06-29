package dev.debayan.auth.repository;

import dev.debayan.auth.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UserRepository extends JpaRepository<User, UUID> {
    Optional<User> findByGoogleSubjectId(String googleSubjectId);
    Optional<User> findByEmail(String email);
}
