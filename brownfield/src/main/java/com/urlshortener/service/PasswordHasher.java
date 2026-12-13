package com.urlshortener.service;

import de.mkammerer.argon2.Argon2;
import de.mkammerer.argon2.Argon2Factory;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/** Argon2id password hashing and verification. Passwords are never retained by this class. */
public final class PasswordHasher {
    /** Maximum encoded password size. Inputs are rejected, never truncated. */
    public static final int MAX_PASSWORD_UTF8_BYTES = 1024;
    private static final int ITERATIONS = 3;
    private static final int MEMORY_KIB = 65_536;
    private static final int PARALLELISM = 1;

    public String hash(char[] password) {
        validate(password);
        char[] copy = password.clone();
        try {
            Argon2 argon2 = Argon2Factory.create(Argon2Factory.Argon2Types.ARGON2id);
            return argon2.hash(ITERATIONS, MEMORY_KIB, PARALLELISM, copy);
        } finally {
            wipe(copy);
        }
    }

    /** Returns false for malformed or unsupported stored hashes; it never reveals parse details. */
    public boolean verify(char[] password, String encodedHash) {
        if (encodedHash == null || encodedHash.isBlank()) return false;
        validate(password);
        char[] copy = password.clone();
        try {
            Argon2 argon2 = Argon2Factory.create(Argon2Factory.Argon2Types.ARGON2id);
            return argon2.verify(encodedHash, copy);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            return false;
        } finally {
            wipe(copy);
        }
    }

    private static void validate(char[] password) {
        if (password == null || password.length == 0) {
            throw new IllegalArgumentException("Password must not be empty");
        }
        try {
            ByteBuffer encoded = StandardCharsets.UTF_8.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(password));
            if (encoded.remaining() > MAX_PASSWORD_UTF8_BYTES) {
                throw new IllegalArgumentException("Password exceeds the maximum supported size");
            }
        } catch (CharacterCodingException exception) {
            throw new IllegalArgumentException("Password contains invalid Unicode", exception);
        }
    }

    private static void wipe(char[] value) {
        for (int index = 0; index < value.length; index++) value[index] = '\0';
    }
}
