package io.github.threehats.portal.menu;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves the size bound, the lifetime, the owner check and the recovery of a lost token. */
class MenuStateCacheTest {

    private final AtomicLong now = new AtomicLong(1_000_000L);

    private MenuStateCache cache(int max) {
        return new MenuStateCache(max, Duration.ofMinutes(30), now::get);
    }

    @Test
    void keepsTheTokenShortEnoughForAComponentId() {
        MenuStateCache cache = cache(10);
        String token = cache.put("u1", "g1", MenuState.landing(MenuHub.WORLD));

        assertEquals(MenuStateCache.TOKEN_LENGTH, token.length());
        assertTrue(token.startsWith(MenuStateCache.PREFIX));
        assertTrue(MenuIds.of(MenuIds.CAPABILITY, token).length() <= MenuIds.MAX_LENGTH);
    }

    @Test
    void readsAStoredStateBack() {
        MenuStateCache cache = cache(10);
        MenuState state = MenuState.landing(MenuHub.SHEET)
            .toGroup("Checks", null)
            .withParam("skill", "ath");
        String token = cache.put("u1", "g1", state);

        MenuStateCache.Recovery recovery = cache.recover(token, "u1", "g1");

        assertTrue(recovery.exact());
        assertEquals("Checks", recovery.state().group());
        assertEquals("ath", recovery.state().param("skill"));
    }

    @Test
    void dropsTheLeastRecentlyReadEntryAboveTheBound() {
        MenuStateCache cache = cache(3);
        String first = cache.put("u1", "g1", MenuState.landing(MenuHub.WORLD));
        String second = cache.put("u1", "g1", MenuState.landing(MenuHub.WORLD));
        String third = cache.put("u1", "g1", MenuState.landing(MenuHub.WORLD));

        // Reading the first entry moves it to the front of the order.
        assertTrue(cache.resolve(first, "u1", "g1").isPresent());
        String fourth = cache.put("u1", "g1", MenuState.landing(MenuHub.WORLD));

        assertEquals(3, cache.size());
        assertTrue(cache.resolve(first, "u1", "g1").isPresent());
        assertTrue(cache.resolve(third, "u1", "g1").isPresent());
        assertTrue(cache.resolve(fourth, "u1", "g1").isPresent());
        assertTrue(cache.resolve(second, "u1", "g1").isEmpty());
    }

    @Test
    void neverGrowsPastTheBound() {
        MenuStateCache cache = cache(50);
        for (int i = 0; i < 5000; i++) {
            cache.put("u" + i, "g1", MenuState.landing(MenuHub.PARTY));
        }
        assertEquals(50, cache.size());
        assertEquals(50, cache.maxEntries());
    }

    @Test
    void forgetsAnEntryAfterItsLifetime() {
        MenuStateCache cache = cache(10);
        String token = cache.put("u1", "g1", MenuState.landing(MenuHub.ENCOUNTER));

        now.addAndGet(Duration.ofMinutes(31).toMillis());

        assertTrue(cache.resolve(token, "u1", "g1").isEmpty());
    }

    @Test
    void refusesATokenThatAnotherUserSends() {
        MenuStateCache cache = cache(10);
        MenuState state = MenuState.landing(MenuHub.SHEET).toGroup("Checks", null);
        String token = cache.put("owner", "g1", state);

        assertTrue(cache.resolve(token, "someone-else", "g1").isEmpty());
        assertTrue(cache.recover(token, "someone-else", "g1").rebuilt());
    }

    @Test
    void rebuildsTheLandingScreenAfterAMiss() {
        MenuStateCache cache = cache(10);
        String token = cache.put("u1", "g1", MenuState.landing(MenuHub.WORLD).toGroup("Scenes", null));
        cache.clear();

        MenuStateCache.Recovery recovery = cache.recover(token, "u1", "g1");

        assertTrue(recovery.found());
        assertTrue(recovery.rebuilt());
        assertFalse(recovery.exact());
        assertEquals(MenuHub.WORLD, recovery.hub());
        assertEquals(MenuStep.HUB, recovery.state().step());
        assertNull(recovery.state().group());
    }

    @Test
    void readsTheHubAndTheStepOutOfTheTokenAlone() {
        MenuStateCache cache = cache(10);
        MenuState state = new MenuState(MenuStep.FORM, MenuHub.ROLL, "Checks", "post_roll",
            Map.of(), 0, null, 0, null, null);
        String token = cache.put("u1", "g1", state);
        cache.clear();

        assertEquals(MenuHub.ROLL, MenuStateCache.hubOf(token).orElseThrow());
        assertEquals(MenuStep.FORM, MenuStateCache.stepOf(token));
    }

    @Test
    void reportsAnUnreadableTokenAsExpired() {
        MenuStateCache cache = cache(10);

        MenuStateCache.Recovery recovery = cache.recover("~ZZnothing", "u1", "g1");

        assertTrue(recovery.expired());
        assertNull(recovery.hub());
        assertNull(recovery.state());
    }

    @Test
    void givesADifferentTokenEachTime() {
        MenuStateCache cache = cache(10);
        String first = cache.put("u1", "g1", MenuState.landing(MenuHub.HELP));
        String second = cache.put("u1", "g1", MenuState.landing(MenuHub.HELP));

        assertNotEquals(first, second);
    }

    @Test
    void keepsTheEntriesOfOneUserWhenAnotherUserFillsTheStore() {
        MenuStateCache cache = new MenuStateCache();
        String kept = cache.put("u2", "g1", MenuState.landing(MenuHub.SHEET));
        String latest = null;
        for (int i = 0; i < 5000; i++) {
            latest = cache.put("u1", "g1", MenuState.landing(MenuHub.WORLD));
        }

        assertTrue(cache.resolve(kept, "u2", "g1").isPresent());
        assertTrue(cache.resolve(latest, "u1", "g1").isPresent());
        assertEquals(MenuStateCache.DEFAULT_MAX_PER_OWNER + 1, cache.size());
    }

    @Test
    void dropsTheLeastRecentlyReadEntryOfOneUserAboveTheUserBound() {
        MenuStateCache cache = new MenuStateCache(100, 2, Duration.ofMinutes(30), now::get);
        String first = cache.put("u1", "g1", MenuState.landing(MenuHub.WORLD));
        String second = cache.put("u1", "g1", MenuState.landing(MenuHub.WORLD));

        assertTrue(cache.resolve(first, "u1", "g1").isPresent());
        String third = cache.put("u1", "g1", MenuState.landing(MenuHub.WORLD));

        assertTrue(cache.resolve(first, "u1", "g1").isPresent());
        assertFalse(cache.resolve(second, "u1", "g1").isPresent());
        assertTrue(cache.resolve(third, "u1", "g1").isPresent());
    }

    @Test
    void refusesATokenThatTheSameUserSendsInAnotherGuild() {
        MenuStateCache cache = cache(10);
        MenuState state = MenuState.landing(MenuHub.SHEET).toGroup("Checks", null);
        String token = cache.put("u1", "guild-a", state);

        assertTrue(cache.resolve(token, "u1", "guild-b").isEmpty());
        assertTrue(cache.recover(token, "u1", "guild-b").rebuilt());
        assertTrue(cache.recover(token, "u1", "guild-a").exact());
    }

    @Test
    void refusesAStateWithNoOwner() {
        MenuStateCache cache = cache(10);

        assertThrows(IllegalArgumentException.class,
            () -> cache.put(null, "g1", MenuState.landing(MenuHub.SHEET)));
        assertEquals(0, cache.size());
    }

    @Test
    void aReadWithNoUserGetsNoState() {
        MenuStateCache cache = cache(10);
        String token = cache.put("u1", "g1", MenuState.landing(MenuHub.SHEET).toGroup("Checks", null));

        assertTrue(cache.resolve(token, null, "g1").isEmpty());
    }

    @Test
    void aReadByAnotherUserDoesNotKeepAnEntryOfTheOwnerAlive() {
        MenuStateCache cache = new MenuStateCache(100, 2, Duration.ofMinutes(30), now::get);
        String first = cache.put("u1", "g1", MenuState.landing(MenuHub.SHEET));
        String second = cache.put("u1", "g1", MenuState.landing(MenuHub.SHEET));

        assertTrue(cache.resolve(first, "intruder", "g1").isEmpty());
        cache.put("u1", "g1", MenuState.landing(MenuHub.SHEET));

        assertTrue(cache.resolve(first, "u1", "g1").isEmpty(), "the oldest entry of the owner goes first");
        assertTrue(cache.resolve(second, "u1", "g1").isPresent());
    }
}
