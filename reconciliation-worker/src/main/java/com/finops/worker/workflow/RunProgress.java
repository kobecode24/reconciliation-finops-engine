package com.finops.worker.workflow;

import java.time.LocalDate;

/**
 * Where a run goes on after it moved to a new version of the worker. The old version writes it and the
 * new one reads it, so a later version may add to it, but not rename or remove anything.
 *
 * @param nextReminder null during the review
 * @param reminders    how many were sent
 */
public record RunProgress(Step step, LocalDate nextReminder, int reminders) {

    public enum Step { REVIEW, REMINDERS }

    static final RunProgress REVIEW = new RunProgress(Step.REVIEW, null, 0);
}
