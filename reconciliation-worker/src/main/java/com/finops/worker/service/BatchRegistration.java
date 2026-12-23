package com.finops.worker.service;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.repository.BatchRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.Map;

/** Entry point of every file, whether uploaded by a user or picked up from a server. */
@Service
@RequiredArgsConstructor
public class BatchRegistration {

    private final BatchRepository batches;
    private final EventPublisher events;

    /** Does nothing if the batch is already known. */
    @Transactional
    public void register(ReconciliationBatch batch) {
        if (batches.existsById(batch.getId())) {
            return;
        }
        batches.save(batch);
        Map<String, Object> state = new HashMap<>();
        state.put("fileName", batch.getFileName());
        state.put("sizeBytes", batch.getFileSizeBytes());
        state.put("accountId", batch.getAccountId());
        state.put("side", batch.getSide());
        events.audit("BATCH_UPLOADED", EventPublisher.Action.FILE_UPLOAD, "ReconciliationBatch", batch.getId(),
                batch.getUploadedBy(), null, state);
    }
}
