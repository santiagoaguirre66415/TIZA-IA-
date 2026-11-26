package com.tizaia.repository;

import com.tizaia.model.Payment;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface PaymentRepository extends JpaRepository<Payment, Long> {
    Optional<Payment> findByReference(String reference);
    Optional<Payment> findByReferenceAndUserId(String reference, Long userId);
    List<Payment> findTop20ByUserIdOrderByIdDesc(Long userId);

    /** Bloqueo de fila: webhook y retorno del navegador pueden llegar a la vez y no deben acreditar dos veces. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.reference = :reference")
    Optional<Payment> lockByReference(String reference);
}
