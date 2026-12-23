package com.autosre.gateway.controller;

import com.autosre.gateway.entity.PendingApprovalEntity;
import com.autosre.gateway.repository.PendingApprovalRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ApprovalControllerTest {

    @Mock
    private PendingApprovalRepository approvalRepository;

    @Test
    @DisplayName("Approve returns 404 when plan not found")
    void approveNotFound() {
        ApprovalController controller = new ApprovalController(approvalRepository);
        UUID planId = UUID.randomUUID();
        when(approvalRepository.findByPlanId(planId)).thenReturn(Optional.empty());

        ResponseEntity<?> response = controller.approve(planId.toString(), "admin@example.com");
        assertTrue(response.getStatusCode().is4xxClientError());
    }

    @Test
    @DisplayName("Approve returns 404 for malformed plan id")
    void approveMalformedPlanId() {
        ApprovalController controller = new ApprovalController(approvalRepository);

        ResponseEntity<?> response = controller.approve("not-a-uuid", "admin");
        assertTrue(response.getStatusCode().is4xxClientError());
    }

    @Test
    @DisplayName("Approve updates entity and returns success")
    void approveSuccess() {
        ApprovalController controller = new ApprovalController(approvalRepository);
        UUID planId = UUID.randomUUID();
        PendingApprovalEntity entity = PendingApprovalEntity.create(
                planId.toString(), "scaling-agent", "[]", "ASYNC", 0.85);
        when(approvalRepository.findByPlanId(planId)).thenReturn(Optional.of(entity));

        ResponseEntity<?> response = controller.approve(planId.toString(), "admin@example.com");
        assertTrue(response.getStatusCode().is2xxSuccessful());
        verify(approvalRepository).save(entity);
    }

    @Test
    @DisplayName("Approve returns conflict when already processed")
    void approveAlreadyProcessed() {
        ApprovalController controller = new ApprovalController(approvalRepository);
        UUID planId = UUID.randomUUID();
        PendingApprovalEntity entity = PendingApprovalEntity.create(
                planId.toString(), "scaling-agent", "[]", "SYNC", 0.85);
        entity.approve("first-approver");
        when(approvalRepository.findByPlanId(planId)).thenReturn(Optional.of(entity));

        ResponseEntity<?> response = controller.approve(planId.toString(), "second-approver");
        assertTrue(response.getStatusCode().value() == 409);
    }

    @Test
    @DisplayName("Reject returns 404 when plan not found")
    void rejectNotFound() {
        ApprovalController controller = new ApprovalController(approvalRepository);
        UUID planId = UUID.randomUUID();
        when(approvalRepository.findByPlanId(planId)).thenReturn(Optional.empty());

        ResponseEntity<?> response = controller.reject(planId.toString(), "admin", "Not approved");
        assertTrue(response.getStatusCode().is4xxClientError());
    }

    @Test
    @DisplayName("Reject updates entity and returns success")
    void rejectSuccess() {
        ApprovalController controller = new ApprovalController(approvalRepository);
        UUID planId = UUID.randomUUID();
        PendingApprovalEntity entity = PendingApprovalEntity.create(
                planId.toString(), "security-agent", "[]", "SYNC", 0.60);
        when(approvalRepository.findByPlanId(planId)).thenReturn(Optional.of(entity));

        ResponseEntity<?> response = controller.reject(planId.toString(), "admin@example.com", "Needs review");
        assertTrue(response.getStatusCode().is2xxSuccessful());
        verify(approvalRepository).save(entity);
    }
}
