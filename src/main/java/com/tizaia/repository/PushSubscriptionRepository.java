package com.tizaia.repository;

import com.tizaia.model.PushSubscription;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface PushSubscriptionRepository extends JpaRepository<PushSubscription, Long> {
    List<PushSubscription> findByUserId(Long userId);
    Optional<PushSubscription> findByEndpointHash(String endpointHash);
    long countByUserId(Long userId);

    @Modifying
    @Transactional
    @Query("delete from PushSubscription p where p.userId = :userId")
    int deleteAllFor(Long userId);

    @Modifying
    @Transactional
    @Query("delete from PushSubscription p where p.endpointHash = :hash and p.userId = :userId")
    int deleteOwn(String hash, Long userId);
}