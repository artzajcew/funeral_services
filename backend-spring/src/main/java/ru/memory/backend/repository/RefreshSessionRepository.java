package ru.memory.backend.repository;

import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.memory.backend.domain.RefreshSession;

public interface RefreshSessionRepository extends JpaRepository<RefreshSession, String> {
    void deleteByUserId(Integer userId);
    void deleteByUserIdAndExpiresAtBefore(Integer userId, Instant now);
}
