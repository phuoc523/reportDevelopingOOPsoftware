package com.scentstation.identity.security;

import static java.nio.charset.StandardCharsets.UTF_8;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

public final class PasswordInput {
    private static final int BCRYPT_MAX_BYTES = 72;

    private PasswordInput() {}

    public static String encode(PasswordEncoder encoder, String input) {
        if (input.getBytes(UTF_8).length > BCRYPT_MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password must be at most 72 UTF-8 bytes");
        }
        return encoder.encode(input);
    }
}
