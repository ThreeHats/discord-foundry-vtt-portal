package io.github.threehats.portal.persistence;

import jakarta.enterprise.event.Event;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

/** Proves that only a pairing tells the caches that the relay of the guild can be different. */
class GuildConfigChangeEventTest {

    @SuppressWarnings("unchecked")
    private final Event<GuildConfigChanged> changes = mock(Event.class);

    private GuildConfigRepository repo() {
        GuildConfigRepository repo = spy(new GuildConfigRepository());
        repo.changes = changes;
        return repo;
    }

    @Test
    void aPairingSaysThatTheRelayChanged() {
        GuildConfigRepository repo = repo();
        GuildConfig row = new GuildConfig();
        row.guildId = "900";
        doReturn(null).when(repo).findById("900");
        doNothing().when(repo).persist(any(GuildConfig.class));

        repo.upsert(row);

        verify(changes).fire(new GuildConfigChanged("900", true));
    }

    @Test
    void aSettingsChangeSaysThatTheRelayIsTheSame() {
        repo().changed("900");

        verify(changes).fire(new GuildConfigChanged("900", false));
    }
}
