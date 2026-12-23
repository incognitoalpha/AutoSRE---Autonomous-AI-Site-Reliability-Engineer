package com.autosre.gateway.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * JPA entity for pending approval records shared with recommendation-service.
 * Mirrors the {@code pending_approvals} table created by Flyway.
 *
 * <p>Bounded context: {@code api-gateway-service}</p>
 */
@Entity
@Table(name = "pending_approvals")
public class PendingApprovalEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, unique = true)
    private UUID planId;

    @Column(nullable = false)
    private String agentId;

    @Column(nullable = false)
    private String alertId;

    @Column(nullable = false)
    private String serviceId;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String actionsJson;

    @Column(nullable = false)
    private String riskLevel;

    @Column(nullable = false)
    private double confidenceScore;

    @Column(nullable = false)
    private String tier;

    @Column(nullable = false)
    private Instant createdAt;

    private Instant approvedAt;

    private Instant rejectedAt;

    private String approvedBy;

    private String rejectionReason;

    @Column(nullable = false)
    private Instant expiresAt;

    @Column(nullable = false)
    private boolean notified;

    protected PendingApprovalEntity() {
    }

    /**
     * Creates a pending approval entity for tests and internal use.
     *
     * @param planId plan UUID
     * @param agentId producing agent
     * @param actionsJson serialized remediation actions
     * @param tier approval tier
     * @param confidenceScore confidence score
     * @return new pending approval entity
     */
    public static PendingApprovalEntity create(String planId, String agentId, String actionsJson,
                                                String tier, double confidenceScore) {
        PendingApprovalEntity entity = new PendingApprovalEntity();
        entity.planId = UUID.fromString(planId);
        entity.agentId = agentId;
        entity.alertId = "test-alert";
        entity.serviceId = "test-service";
        entity.actionsJson = actionsJson;
        entity.riskLevel = "HIGH";
        entity.confidenceScore = confidenceScore;
        entity.tier = tier;
        entity.createdAt = Instant.now();
        entity.expiresAt = entity.createdAt.plusSeconds(3600);
        entity.notified = false;
        return entity;
    }

    public UUID getId() { return id; }
    public UUID getPlanId() { return planId; }
    public String getAgentId() { return agentId; }
    public String getAlertId() { return alertId; }
    public String getServiceId() { return serviceId; }
    public String getActionsJson() { return actionsJson; }
    public String getRiskLevel() { return riskLevel; }
    public double getConfidenceScore() { return confidenceScore; }
    public String getTier() { return tier; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getApprovedAt() { return approvedAt; }
    public Instant getRejectedAt() { return rejectedAt; }
    public String getApprovedBy() { return approvedBy; }
    public String getRejectionReason() { return rejectionReason; }
    public Instant getExpiresAt() { return expiresAt; }
    public boolean isNotified() { return notified; }

    /**
     * Returns true when this approval was already approved or rejected.
     *
     * @return true if processed
     */
    public boolean isProcessed() {
        return approvedAt != null || rejectedAt != null;
    }

    /**
     * Returns true when this approval expired without a decision.
     *
     * @return true if expired
     */
    public boolean isExpired() {
        return !isProcessed() && Instant.now().isAfter(expiresAt);
    }

    /**
     * Marks this approval as approved.
     *
     * @param decidedBy approver identifier
     */
    public void approve(String decidedBy) {
        this.approvedAt = Instant.now();
        this.approvedBy = decidedBy;
    }

    /**
     * Marks this approval as rejected.
     *
     * @param decidedBy rejector identifier
     * @param reason rejection reason
     */
    public void reject(String decidedBy, String reason) {
        this.rejectedAt = Instant.now();
        this.approvedBy = decidedBy;
        this.rejectionReason = reason;
    }
}
