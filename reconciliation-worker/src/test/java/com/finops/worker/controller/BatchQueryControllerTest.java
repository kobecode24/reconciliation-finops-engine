package com.finops.worker.controller;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.enums.BatchStatus;
import com.finops.worker.domain.repository.BatchRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Unit tests for BatchQueryController — verifies query, pagination, and stats endpoints.
 */
@ExtendWith(MockitoExtension.class)
class BatchQueryControllerTest {

    @Mock
    private BatchRepository batchRepository;

    @InjectMocks
    private BatchQueryController controller;

    @Test
    @DisplayName("GET /{id} should return batch when found")
    void shouldReturnBatchById() {
        UUID id = UUID.randomUUID();
        ReconciliationBatch batch = ReconciliationBatch.builder()
                .id(id)
                .fileName("transactions.csv")
                .filePath("batches/2026/03/04/" + id + "/transactions.csv")
                .status(BatchStatus.COMPLETED)
                .totalRecords(1000)
                .matchedRecords(950)
                .unmatchedRecords(50)
                .uploadedBy("analyst-1")
                .build();

        when(batchRepository.findById(id)).thenReturn(Optional.of(batch));

        ResponseEntity<BatchQueryController.BatchResponse> response = controller.getBatch(id);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().id()).isEqualTo(id);
        assertThat(response.getBody().fileName()).isEqualTo("transactions.csv");
        assertThat(response.getBody().status()).isEqualTo("COMPLETED");
        assertThat(response.getBody().matchedRecords()).isEqualTo(950);
    }

    @Test
    @DisplayName("GET /{id} should return 404 when not found")
    void shouldReturn404WhenNotFound() {
        UUID id = UUID.randomUUID();
        when(batchRepository.findById(id)).thenReturn(Optional.empty());

        ResponseEntity<BatchQueryController.BatchResponse> response = controller.getBatch(id);

        assertThat(response.getStatusCode().value()).isEqualTo(404);
    }

    @Test
    @DisplayName("GET / should return paginated batches")
    void shouldReturnPaginatedBatches() {
        ReconciliationBatch batch = ReconciliationBatch.builder()
                .id(UUID.randomUUID())
                .fileName("test.csv")
                .filePath("batches/test")
                .status(BatchStatus.PENDING)
                .uploadedBy("admin")
                .build();

        Page<ReconciliationBatch> page = new PageImpl<>(List.of(batch));
        when(batchRepository.findAll(any(PageRequest.class))).thenReturn(page);

        Page<BatchQueryController.BatchResponse> result = controller.listBatches(0, 20);

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().get(0).fileName()).isEqualTo("test.csv");
    }

    @Test
    @DisplayName("GET /stats should return StatsResponse matching frontend BatchStats shape")
    void shouldReturnStats() {
        when(batchRepository.count()).thenReturn(100L);
        when(batchRepository.countByStatus(BatchStatus.COMPLETED)).thenReturn(80L);
        when(batchRepository.countByStatus(BatchStatus.PROCESSING)).thenReturn(5L);
        when(batchRepository.sumTotalRecords()).thenReturn(50000L);
        when(batchRepository.sumMatchedRecords()).thenReturn(49250L);
        when(batchRepository.sumDiscrepancies()).thenReturn(750L);

        BatchQueryController.StatsResponse stats = controller.getStats();

        assertThat(stats.totalBatches()).isEqualTo(100L);
        assertThat(stats.completedBatches()).isEqualTo(80L);
        assertThat(stats.processingBatches()).isEqualTo(5L);
        assertThat(stats.totalReconciled()).isEqualTo(50000L);
        assertThat(stats.matchRate()).isEqualTo("98.50");
        assertThat(stats.discrepancyCount()).isEqualTo(750L);
    }

    @Test
    @DisplayName("GET /stats should return 0.00 matchRate when no records reconciled (division-by-zero guard)")
    void shouldReturnZeroMatchRateOnEmptyDatabase() {
        when(batchRepository.count()).thenReturn(0L);
        when(batchRepository.countByStatus(BatchStatus.COMPLETED)).thenReturn(0L);
        when(batchRepository.countByStatus(BatchStatus.PROCESSING)).thenReturn(0L);
        when(batchRepository.sumTotalRecords()).thenReturn(0L);
        when(batchRepository.sumMatchedRecords()).thenReturn(0L);
        when(batchRepository.sumDiscrepancies()).thenReturn(0L);

        BatchQueryController.StatsResponse stats = controller.getStats();

        assertThat(stats.totalBatches()).isEqualTo(0L);
        assertThat(stats.matchRate()).isEqualTo("0.00");
    }
}

