package io.github.threehats.portal.persistence;

import io.github.threehats.portal.service.KeyCipher;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Proves that the start counts each stored relay key that the current encryption key cannot read. */
class StoredKeyCheckTest {

    private static final KeyCipher CURRENT = new KeyCipher("0".repeat(64));
    private static final KeyCipher PREVIOUS = new KeyCipher("1".repeat(64));

    private static GuildConfig row(KeyCipher cipher) {
        GuildConfig row = new GuildConfig();
        row.storeApiKey(cipher, "relay-key");
        return row;
    }

    @Test
    void aKeyOfADifferentEncryptionKeyCounts() {
        assertEquals(0, GuildConfigRepository.unreadableKeys(List.of(row(CURRENT), row(CURRENT)), CURRENT));
        assertEquals(2, GuildConfigRepository.unreadableKeys(
            List.of(row(PREVIOUS), row(CURRENT), row(PREVIOUS)), CURRENT));
        assertEquals(0, GuildConfigRepository.unreadableKeys(List.of(), CURRENT));
    }

    @Test
    void theWarningGivesTheCountAndTheTwoRepairs() {
        assertEquals("The bot cannot decrypt the stored relay key of 1 server. Restore the old "
            + "BOT_CREDENTIALS_ENCRYPTION_KEY, or pair again with `/settings` → Connect to relay in each of "
            + "these servers.", GuildConfigRepository.unreadableKeysWarning(1));
        assertEquals("The bot cannot decrypt the stored relay key of 3 servers. Restore the old "
            + "BOT_CREDENTIALS_ENCRYPTION_KEY, or pair again with `/settings` → Connect to relay in each of "
            + "these servers.", GuildConfigRepository.unreadableKeysWarning(3));
    }
}
