package com.finops.worker.parser;

/** The file cannot be read. The message is shown to the user; trying again would not help. */
public class StatementFormatException extends RuntimeException {

    public StatementFormatException(String message) {
        super(message);
    }

    public StatementFormatException(int line, String message) {
        super("Line " + line + ": " + message);
    }
}
