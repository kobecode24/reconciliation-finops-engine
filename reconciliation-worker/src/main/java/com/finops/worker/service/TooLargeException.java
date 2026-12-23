package com.finops.worker.service;

/** More transactions than fit into the memory of the worker. Trying again does not help. */
public class TooLargeException extends RuntimeException {

    TooLargeException(long items, long most) {
        super("There are %,d open transactions, and the server has memory for %,d. Choose an earlier end date, or ask for more memory"
                .formatted(items, most));
    }
}
