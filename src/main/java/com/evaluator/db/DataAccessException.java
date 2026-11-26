package com.evaluator.db;

/**
 * Unchecked wrapper for SQL errors, so callers don't need try/catch around every
 * repository call. The UI turns it into a friendly error dialog.
 */
public class DataAccessException extends RuntimeException {

    public DataAccessException(String message, Throwable cause) {
        super(message, cause);
    }
}
