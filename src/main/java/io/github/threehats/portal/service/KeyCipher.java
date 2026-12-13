package io.github.threehats.portal.service;

import io.github.threehats.portal.config.BotConfig;
import io.quarkus.runtime.Startup;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Encrypts the relay keys that the bot stores, with AES-256-GCM.
 *
 * <p>A stored value is {@code v1:} and then base64 of the 12-byte nonce and the ciphertext.
 * Each write uses a new random nonce. The key is {@code BOT_CREDENTIALS_ENCRYPTION_KEY}, 64 hex
 * characters. The bot does not start without it.
 */
@Startup
@ApplicationScoped
public class KeyCipher {

    public static final String PREFIX = "v1:";

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    @Inject BotConfig config;

    private SecretKeySpec key;

    KeyCipher() {
    }

    public KeyCipher(String hexKey) {
        this.key = parseKey(hexKey);
    }

    @PostConstruct
    void init() {
        key = parseKey(config.credentialsEncryptionKey().orElse(""));
    }

    private static SecretKeySpec parseKey(String hexKey) {
        String hex = hexKey == null ? "" : hexKey.strip();
        if (!hex.matches("[0-9a-fA-F]{64}")) {
            throw new IllegalStateException("BOT_CREDENTIALS_ENCRYPTION_KEY must be 64 hex characters. "
                + "Generate it with: openssl rand -hex 32");
        }
        return new SecretKeySpec(HexFormat.of().parseHex(hex), "AES");
    }

    private static boolean isEncrypted(String stored) {
        return stored != null && stored.startsWith(PREFIX);
    }

    public String encrypt(String plain) {
        byte[] nonce = new byte[NONCE_BYTES];
        RANDOM.nextBytes(nonce);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            byte[] sealed = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] out = ByteBuffer.allocate(nonce.length + sealed.length).put(nonce).put(sealed).array();
            return PREFIX + Base64.getEncoder().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot encrypt the relay key", e);
        }
    }

    /** Throws {@link IllegalStateException} when the value is not {@code v1:}, or the key or the data is wrong. */
    public String decrypt(String stored) {
        if (!isEncrypted(stored)) throw new IllegalStateException("The stored relay key is not encrypted");
        try {
            byte[] raw = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            if (raw.length <= NONCE_BYTES) throw new IllegalStateException("The stored relay key is too short");
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, raw, 0, NONCE_BYTES));
            byte[] plain = cipher.doFinal(raw, NONCE_BYTES, raw.length - NONCE_BYTES);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("Cannot decrypt the stored relay key. "
                + "Check BOT_CREDENTIALS_ENCRYPTION_KEY, or pair the server again", e);
        }
    }
}
