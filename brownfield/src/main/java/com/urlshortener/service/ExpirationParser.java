package com.urlshortener.service;

import java.time.Instant;
import java.time.format.DateTimeParseException;

/** Strict parser for the API's ISO-8601 UTC instant representation. */
public final class ExpirationParser {
    private ExpirationParser() { }

    /**
     * Parses an ISO-8601 instant with a literal uppercase {@code Z} suffix.
     * Numeric offsets, including {@code +00:00}, are intentionally rejected.
     *
     * @throws IllegalArgumentException if the value is malformed or is not UTC-Z syntax
     */
    public static Instant parseUtcInstant(String value) {
        if (value == null || value.isEmpty() || value.charAt(value.length() - 1) != 'Z') {
            throw new IllegalArgumentException("expiresAt must be an ISO-8601 UTC instant ending in Z");
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException exception) {
            throw new IllegalArgumentException("expiresAt must be a valid ISO-8601 UTC instant ending in Z", exception);
        }
    }
}
