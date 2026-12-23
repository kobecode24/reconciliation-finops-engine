package com.finops.worker.workflow;

import io.temporal.failure.ApplicationFailure;

/** Tells errors that the user can do something about from internal ones. */
final class Failures {

    private static final String USER_ERROR = "UserError";

    static final String INTERNAL = "Internal error. The details are in the log of the worker";

    private Failures() {
    }

    /** An error that will not go away by trying again, with a message for the user. */
    static ApplicationFailure userError(String message) {
        return ApplicationFailure.newNonRetryableFailure(message, USER_ERROR);
    }

    static String message(Exception e) {
        return e.getCause() instanceof ApplicationFailure failure && USER_ERROR.equals(failure.getType())
                ? failure.getOriginalMessage()
                : INTERNAL;
    }
}
