package com.evaluator.pdf;

/**
 * A PDF could not be opened. The message is written for the teacher
 * ("The PDF is password-protected"), so it can be shown as the sheet's failure reason.
 */
public class PdfOpenException extends Exception {

    public PdfOpenException(String message, Throwable cause) {
        super(message, cause);
    }
}
