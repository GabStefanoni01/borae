package com.borae.auth;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, UUID> {
    void deleteAllByUserId(UUID userId);

    void deleteAllByUserIdAndIdNot(UUID userId, UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from PasswordResetToken t where t.tokenHash = :hash and t.usedAt is null and t.expiresAt > :now")
    Optional<PasswordResetToken> findValidForUpdate(@Param("hash") String hash, @Param("now") Instant now);
}
