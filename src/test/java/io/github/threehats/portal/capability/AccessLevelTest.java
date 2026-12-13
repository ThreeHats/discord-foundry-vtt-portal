package io.github.threehats.portal.capability;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccessLevelTest {

    @Test
    void aNullLevelDemandsNothing() {
        for (AccessLevel level : AccessLevel.values()) {
            assertTrue(level.permits(null), level.name());
        }
    }

    @Test
    void aPlayerRunsOnlyPlayerEntries() {
        assertTrue(AccessLevel.PLAYER.permits(AccessLevel.PLAYER));
        assertFalse(AccessLevel.PLAYER.permits(AccessLevel.GM));
        assertFalse(AccessLevel.PLAYER.permits(AccessLevel.DESTRUCTIVE));
        assertTrue(AccessLevel.GM.permits(AccessLevel.DESTRUCTIVE));
    }

    @Test
    void noLinkLevelPermitsABotSetting() {
        assertFalse(AccessLevel.PLAYER.permits(AccessLevel.ADMIN));
        assertFalse(AccessLevel.GM.permits(AccessLevel.ADMIN));
        assertFalse(AccessLevel.ADMIN.requiresConfirm());
    }

    @Test
    void theOverlayCannotDeclareABotSetting() {
        assertThrows(IllegalArgumentException.class, () -> AccessLevel.fromJson("admin"));
    }
}
