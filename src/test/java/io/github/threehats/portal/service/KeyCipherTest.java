package io.github.threehats.portal.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeyCipherTest {

    private static final String KEY = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String OTHER_KEY = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210";
    private static final String RELAY_KEY = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90";

    private final KeyCipher cipher = new KeyCipher(KEY);

    @Test
    @DisplayName("a stored key decrypts to the same text and fits the column")
    void roundTrip() {
        String stored = cipher.encrypt(RELAY_KEY);
        assertTrue(stored.startsWith("v1:"));
        assertEquals(127, stored.length());
        assertEquals(RELAY_KEY, cipher.decrypt(stored));
    }

    @Test
    @DisplayName("a wrong key does not decrypt")
    void wrongKeyFails() {
        String stored = cipher.encrypt(RELAY_KEY);
        assertThrows(IllegalStateException.class, () -> new KeyCipher(OTHER_KEY).decrypt(stored));
    }

    @Test
    @DisplayName("a changed byte does not decrypt")
    void changedByteFails() {
        String stored = cipher.encrypt(RELAY_KEY);
        byte[] raw = Base64.getDecoder().decode(stored.substring(3));
        raw[raw.length / 2] ^= 0x01;
        String changed = "v1:" + Base64.getEncoder().encodeToString(raw);
        assertThrows(IllegalStateException.class, () -> cipher.decrypt(changed));
    }

    @Test
    @DisplayName("two writes of the same key differ")
    void noncePerWrite() {
        assertNotEquals(cipher.encrypt(RELAY_KEY), cipher.encrypt(RELAY_KEY));
    }

    @Test
    @DisplayName("a value with no v1 prefix does not decrypt")
    void plainValueFails() {
        assertThrows(IllegalStateException.class, () -> cipher.decrypt(RELAY_KEY));
    }

    @Test
    @DisplayName("a missing or short encryption key stops the start")
    void badKeyRefused() {
        assertThrows(IllegalStateException.class, () -> new KeyCipher(""));
        assertThrows(IllegalStateException.class, () -> new KeyCipher("abcd"));
        assertThrows(IllegalStateException.class, () -> new KeyCipher(KEY.replace('a', 'z')));
    }
}
