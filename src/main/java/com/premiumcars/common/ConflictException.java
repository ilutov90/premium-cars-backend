package com.premiumcars.common;

/** The request clashes with data already there (HTTP 409), e.g. a second profit entry for one order. */
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }
}
