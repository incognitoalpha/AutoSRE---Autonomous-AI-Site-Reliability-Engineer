package com.autosre.gateway.controller;

import com.autosre.gateway.dto.RecommendationDto;
import com.autosre.gateway.entity.PendingApprovalEntity;
import com.autosre.gateway.repository.PendingApprovalRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * REST controller for recommendation management.
 *
 * <p>Bounded context: {@code api-gateway-service}</p>
 */
@RestController
@RequestMapping("/api/v1/recommendations")
public class RecommendationController {

    private static final Logger LOG = LoggerFactory.getLogger(RecommendationController.class);

    private final PendingApprovalRepository approvalRepository;
    private final ObjectMapper objectMapper;

    public RecommendationController(PendingApprovalRepository approvalRepository, ObjectMapper objectMapper) {
        this.approvalRepository = approvalRepository;
        this.objectMapper = objectMapper;
    }

    /**
     * Returns paginated recommendations, optionally filtered by status.
     *
     * @param status optional status filter (PENDING, APPROVED, REJECTED)
     * @param page   page number
     * @param size   page size
     * @return paginated recommendations
     */
    @GetMapping
    public ResponseEntity<Page<RecommendationDto>> listRecommendations(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        LOG.info("Listing recommendations: status={}, page={}, size={}", status, page, size);
        PageRequest pageRequest = PageRequest.of(page, size,
                Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<PendingApprovalEntity> entities;
        String normalizedStatus = status == null ? "" : status.trim().toUpperCase(Locale.ROOT);
        entities = switch (normalizedStatus) {
            case "APPROVED" -> approvalRepository.findByApprovedAtIsNotNull(pageRequest);
            case "REJECTED" -> approvalRepository.findByRejectedAtIsNotNull(pageRequest);
            case "PENDING" -> approvalRepository
                    .findByApprovedAtIsNullAndRejectedAtIsNull(pageRequest);
            default -> approvalRepository.findAll(pageRequest);
        };
        Page<RecommendationDto> dtos = entities.map(this::toDto);
        return ResponseEntity.ok(dtos);
    }

    /**
     * Retrieves a specific recommendation by plan ID.
     *
     * @param planId the plan identifier
     * @return recommendation details or 404 if not found
     */
    @GetMapping("/{planId}")
    public ResponseEntity<RecommendationDto> getRecommendation(@PathVariable String planId) {
        LOG.info("Fetching recommendation: planId={}", planId);
        Optional<PendingApprovalEntity> entity;
        try {
            entity = approvalRepository.findByPlanId(UUID.fromString(planId));
        } catch (IllegalArgumentException e) {
            LOG.warn("Invalid planId for recommendation lookup: {}", planId);
            return ResponseEntity.notFound().build();
        }
        return entity.map(this::toDto)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    private RecommendationDto toDto(PendingApprovalEntity entity) {
        List<RecommendationDto.ActionDto> actions = parseActions(entity.getActionsJson());
        long approvedAt = entity.getApprovedAt() != null
                ? entity.getApprovedAt().toEpochMilli()
                : 0L;
        return new RecommendationDto(
                entity.getPlanId().toString(),
                entity.getAgentId(),
                actions,
                entity.getTier(),
                entity.getConfidenceScore(),
                approvedAt,
                entity.getApprovedBy() != null ? entity.getApprovedBy() : "pending"
        );
    }

    private List<RecommendationDto.ActionDto> parseActions(String actionsJson) {
        if (actionsJson == null || actionsJson.isBlank()) {
            return List.of();
        }
        try {
            JsonNode root = objectMapper.readTree(actionsJson);
            if (!root.isArray()) {
                return List.of();
            }
            List<RecommendationDto.ActionDto> actions = new ArrayList<>();
            for (JsonNode node : root) {
                String actionType = node.has("actionType")
                        ? node.get("actionType").asText("")
                        : node.path("type").asText("");
                String target = node.path("target").asText("");
                JsonNode parametersNode = node.get("parameters");
                String parameters;
                if (parametersNode == null || parametersNode.isNull()) {
                    parameters = "{}";
                } else if (parametersNode.isTextual()) {
                    parameters = parametersNode.asText();
                } else {
                    parameters = parametersNode.toString();
                }
                actions.add(new RecommendationDto.ActionDto(actionType, target, parameters));
            }
            return List.copyOf(actions);
        } catch (Exception e) {
            LOG.warn("Failed to parse actions JSON: {}", e.getMessage());
            return List.of();
        }
    }
}
