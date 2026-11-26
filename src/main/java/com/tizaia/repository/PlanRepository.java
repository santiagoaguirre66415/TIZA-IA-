package com.tizaia.repository;

import com.tizaia.model.Plan;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PlanRepository extends JpaRepository<Plan, String> {
    List<Plan> findByActiveTrueAndCodeNotOrderBySortOrderAsc(String excludedCode);
    List<Plan> findByCodeNotOrderBySortOrderAsc(String excludedCode);
}
