package com.finops.worker.workflow;

import java.util.UUID;

/**
 * Argument of every workflow and activity. They run without a logged-in user, so the tenant has to
 * travel with the id.
 */
public record WorkItem(String tenantId, UUID id) {
}
