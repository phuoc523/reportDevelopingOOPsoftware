package com.scentstation.identity.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

class PasswordInputTest {
    @Test
    void allowsExactly72Utf8Bytes() {
        var encoder = mock(PasswordEncoder.class);
        String password = "\u00e9".repeat(36);
        PasswordInput.encode(encoder, password);
        verify(encoder).encode(password);
    }

    @Test
    void rejectsUtf8InputOver72BytesBeforeHashing() {
        var encoder = mock(PasswordEncoder.class);
        String password = "\u00e9".repeat(36) + "a";
        var error = assertThrows(ResponseStatusException.class, () -> PasswordInput.encode(encoder, password));
        assertEquals(HttpStatus.BAD_REQUEST, error.getStatusCode());
        verifyNoInteractions(encoder);
    }
}
