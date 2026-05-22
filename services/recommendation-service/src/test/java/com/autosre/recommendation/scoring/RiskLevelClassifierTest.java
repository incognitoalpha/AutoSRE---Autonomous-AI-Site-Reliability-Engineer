package com.autosre.recommendation.scoring;

import com.autosre.recommendation.model.RemediationRecommendation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RiskLevelClassifierTest {

    private RiskLevelClassifier classifier;

    @BeforeEach
    void setUp() {
        classifier = new RiskLevelClassifier();
    }

    @Test
    void testClassifyNullActions() {
        RemediationRecommendation.RiskLevel risk = classifier.classify("plan1", null, 1);
        assertEquals(RemediationRecommendation.RiskLevel.MEDIUM, risk);
    }

    @Test
    void testClassifyEmptyActions() {
        RemediationRecommendation.RiskLevel risk = classifier.classify("plan1", Collections.emptySet(), 1);
        assertEquals(RemediationRecommendation.RiskLevel.MEDIUM, risk);
    }

    @Test
    void testClassifyHighRisk() {
        RemediationRecommendation.RiskLevel risk = classifier.classify("plan1", Set.of("ROLLBACK_DEPLOYMENT"), 1);
        assertEquals(RemediationRecommendation.RiskLevel.HIGH, risk);
    }

    @Test
    void testClassifyMediumRisk() {
        RemediationRecommendation.RiskLevel risk = classifier.classify("plan1", Set.of("SCALE_DEPLOYMENT"), 1);
        assertEquals(RemediationRecommendation.RiskLevel.MEDIUM, risk);
    }

    @Test
    void testClassifyLowRisk() {
        RemediationRecommendation.RiskLevel risk = classifier.classify("plan1", Set.of("RESTART_POD"), 1);
        assertEquals(RemediationRecommendation.RiskLevel.LOW, risk);
    }

    @Test
    void testClassifyHighBlastRadius() {
        RemediationRecommendation.RiskLevel risk = classifier.classify("plan1", Set.of("RESTART_POD"), 4);
        assertEquals(RemediationRecommendation.RiskLevel.MEDIUM, risk);
    }

    @Test
    void testClassifyByConfidenceLowRisk() {
        RemediationRecommendation.RiskLevel risk = classifier.classifyByConfidence(0.95, Set.of("RESTART_POD"));
        assertEquals(RemediationRecommendation.RiskLevel.LOW, risk);
    }

    @Test
    void testClassifyByConfidenceMediumRisk() {
        RemediationRecommendation.RiskLevel risk = classifier.classifyByConfidence(0.80, Set.of("SCALE_DEPLOYMENT"));
        assertEquals(RemediationRecommendation.RiskLevel.MEDIUM, risk);
    }

    @Test
    void testClassifyByConfidenceHighRiskDueToActions() {
        RemediationRecommendation.RiskLevel risk = classifier.classifyByConfidence(0.95, Set.of("ROLLBACK_DEPLOYMENT"));
        assertEquals(RemediationRecommendation.RiskLevel.HIGH, risk);
    }

    @Test
    void testClassifyByConfidenceHighRiskDueToConfidence() {
        RemediationRecommendation.RiskLevel risk = classifier.classifyByConfidence(0.50, Set.of("RESTART_POD"));
        assertEquals(RemediationRecommendation.RiskLevel.HIGH, risk);
    }
}
