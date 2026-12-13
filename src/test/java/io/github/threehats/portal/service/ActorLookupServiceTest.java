package io.github.threehats.portal.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryDnd5eClient;
import io.github.threehats.portal.relay.RelayException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The sheet read of the active character. The read carries the Foundry user id of the reader,
 * because a read with no user id has the authority of the key.
 */
class ActorLookupServiceTest {

    private static final String USER = "d1";
    private static final String FOUNDRY_USER = "f1";

    private final GuildConfig guild = new GuildConfig();
    private final JsonNode sheet = new ObjectMapper().createObjectNode().put("ok", true);
    private LinkLookup links;
    private ActiveActorService active;
    private FoundryDnd5eClient dnd5e;
    private ActorLookupService service;

    @BeforeEach
    void setUp() {
        guild.guildId = "g1";
        guild.clientId = "c1";
        links = mock(LinkLookup.class);
        active = mock(ActiveActorService.class);
        dnd5e = mock(FoundryDnd5eClient.class);
        when(links.find(guild, USER)).thenReturn(Optional.of(FOUNDRY_USER));
        service = new ActorLookupService();
        service.links = links;
        service.activeActors = active;
        service.dnd5eClient = dnd5e;
    }

    @Test
    @DisplayName("the sheet read carries the Foundry user id of the reader")
    void theReadCarriesTheUserId() {
        when(active.uuid(guild, USER)).thenReturn("Actor.a");
        when(dnd5e.getActorDetails(guild, "Actor.a", FOUNDRY_USER)).thenReturn(sheet);

        assertSame(sheet, service.getActorDetails(guild, USER));

        verify(dnd5e, never()).getActorDetails(guild, "Actor.a", null);
    }

    @Test
    @DisplayName("the read of a named actor carries the Foundry user id of the reader")
    void theReadOfANamedActorCarriesTheUserId() {
        when(dnd5e.getActorDetails(guild, "Actor.b", FOUNDRY_USER)).thenReturn(sheet);

        assertSame(sheet, service.getActorDetails(guild, USER, "Actor.b"));

        when(links.find(guild, USER)).thenReturn(Optional.empty());
        assertNull(service.getActorDetails(guild, USER, "Actor.b"));
    }

    @Test
    @DisplayName("a user with no link reads nothing")
    void noLinkNoRead() {
        when(links.find(guild, USER)).thenReturn(Optional.empty());

        assertNull(service.getActorDetails(guild, USER));

        verifyNoInteractions(dnd5e, active);
    }

    @Test
    @DisplayName("an actor that left the world is forgotten, and the next actor is read as the same user")
    void aStaleActorIsForgottenAndTheNextOneIsRead() {
        when(active.uuid(guild, USER)).thenReturn("Actor.gone", "Actor.next");
        when(dnd5e.getActorDetails(guild, "Actor.gone", FOUNDRY_USER))
            .thenThrow(new RelayException("Actor not found: Actor.gone", 404, true));
        when(dnd5e.getActorDetails(guild, "Actor.next", FOUNDRY_USER)).thenReturn(sheet);

        assertSame(sheet, service.getActorDetails(guild, USER));

        verify(active).forget(guild, USER, "Actor.gone");
    }

    @Test
    @DisplayName("a relay failure that is not a missing actor forgets nothing")
    void aRelayFailureKeepsTheActor() {
        when(active.uuid(guild, USER)).thenReturn("Actor.a");
        RelayException down = new RelayException("Failed to connect to the relay");
        when(dnd5e.getActorDetails(guild, "Actor.a", FOUNDRY_USER)).thenThrow(down);

        assertSame(down, assertThrows(RelayException.class, () -> service.getActorDetails(guild, USER)));

        verify(active, never()).forget(guild, USER, "Actor.a");
        assertFalse(ActorLookupService.isMissingActor(down));
        assertTrue(ActorLookupService.isMissingActor(new RelayException("Actor not found")));
    }
}
