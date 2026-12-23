package com.autosre.gateway.repository;

import com.autosre.gateway.entity.PendingApprovalEntity;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/**
 * Repository for PendingApprovalEntity persistence.
 *
 * <p>Bounded context: {@code api-gateway-service}</p>
 */
@Repository
public interface PendingApprovalRepository extends JpaRepository<PendingApprovalEntity, UUID> {

    Optional<PendingApprovalEntity> findByPlanId(UUID planId);

    Page<PendingApprovalEntity> findByApprovedAtIsNullAndRejectedAtIsNull(Pageable pageable);

    Page<PendingApprovalEntity> findByApprovedAtIsNotNull(Pageable pageable);

    Page<PendingApprovalEntity> findByRejectedAtIsNotNull(Pageable pageable);
}
