package com.tizaia.repository;

import com.tizaia.model.EmailToken;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface EmailTokenRepository extends JpaRepository<EmailToken, Long> {
    Optional<EmailToken> findByTokenHash(String tokenHash);

    @Modifying
    @Transactional
    @Query("delete from EmailToken t where t.userId = :userId and t.purpose = :purpose and t.usedAt is null")
    int deleteUnused(Long userId, EmailToken.Purpose purpose);

    @Modifying
    @Transactional
    @Query("delete from EmailToken t where t.expiresAt < :now")
    int deleteExpired(Instant now);

    @Modifying
    @Transactional
    @Query("delete from EmailToken t where t.userId = :userId")
    int deleteAllFor(Long userId);
}
