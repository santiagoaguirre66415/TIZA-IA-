package com.tizaia.repository;

import com.tizaia.model.RecoveryCode;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface RecoveryCodeRepository extends JpaRepository<RecoveryCode, Long> {
    Optional<RecoveryCode> findByCodeHashAndUserIdAndUsedAtIsNull(String codeHash, Long userId);
    long countByUserIdAndUsedAtIsNull(Long userId);

    @Modifying
    @Transactional
    @Query("delete from RecoveryCode c where c.userId = :userId")
    int deleteAllFor(Long userId);
}
