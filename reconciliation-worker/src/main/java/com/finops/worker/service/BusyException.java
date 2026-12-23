package com.finops.worker.service;

/** There is no room for more large work at the moment. The same request works later. */
public class BusyException extends RuntimeException {

    public BusyException(String message) {
        super(message);
    }
}
