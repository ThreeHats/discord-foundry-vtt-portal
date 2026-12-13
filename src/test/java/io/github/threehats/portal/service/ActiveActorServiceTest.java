package io.github.threehats.portal.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.UserMapping;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.RelayException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ActiveActorServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String USER = "d1";
    private static final String FOUNDRY_USER = "f1";

    private final GuildConfig guild = new GuildConfig();
    private UserMappingRepository mappings;
    private LinkLookup links;
    private FoundryCoreClient core;
    private ActiveActorService service;

    @BeforeEach
    void setUp() {
        guild.guildId = "g1";
        guild.clientId = "c1";
        mappings = mock(UserMappingRepository.class);
        links = mock(LinkLookup.class);
        core = mock(FoundryCoreClient.class);
        when(links.find(guild, USER)).thenReturn(Optional.of(FOUNDRY_USER));
        when(mappings.findActiveActorUuid(any(), any(), any())).thenReturn(Optional.empty());
        service = new ActiveActorService();
        service.userMappingRepo = mappings;
        service.links = links;
        service.coreClient = core;
    }

    private static JsonNode json(String text) throws Exception {
        return MAPPER.readTree(text);
    }

    /** The sheet post reads the player with no store, and treats a relay fault as "no player". */
    @Test
    void aRelayFaultGivesNoPlayerToACallerThatKeepsNothing() {
        when(mappings.findByActiveActorUuid("g1", "c1", "Actor.pc")).thenReturn(Optional.empty());
        when(mappings.findVerifiedInWorld("g1", "c1")).thenReturn(List.of(new UserMapping()));
        when(core.getEntity(guild, "Actor.pc", null)).thenThrow(new RelayException("the relay gave no answer"));

        assertEquals(Optional.empty(), service.playerOf(guild, "Actor.pc"));
        assertThrows(RelayException.class, () -> service.readPlayerOf(guild, "Actor.pc"));
    }

    @Test
    void aStoredActorCostsNoRelayCall() {
        when(mappings.findActiveActorUuid("g1", "c1", USER)).thenReturn(Optional.of("Actor.stored"));

        assertEquals("Actor.stored", service.uuid(guild, USER));
        verifyNoInteractions(core);
    }

    @Test
    void anUnlinkedUserCostsNoRelayCall() {
        when(links.find(guild, "d2")).thenReturn(Optional.empty());

        assertNull(service.uuid(guild, "d2"));
        verifyNoInteractions(core);
    }

    @Test
    void theAnswerFromTheWorldIsReadOnce() throws Exception {
        when(core.getUsers(guild)).thenReturn(json("[{\"id\":\"f1\",\"character\":\"Actor.assigned\"}]"));

        assertEquals("Actor.assigned", service.uuid(guild, USER));
        assertEquals("Actor.assigned", service.uuid(guild, USER));
        verify(core, times(1)).getUsers(guild);
        verify(core, never()).getOwnedActors(any(), anyString());
    }

    @Test
    void theRosterReadsTheOwnedListOnce() throws Exception {
        when(core.getUsers(guild)).thenReturn(json("[{\"id\":\"f1\"}]"));
        when(core.getOwnedActors(guild, FOUNDRY_USER)).thenReturn(json("""
            {"results":[{"uuid":"Actor.npc","subType":"npc"},{"uuid":"Actor.pc","subType":"character"}]}"""));

        ActiveActorService.Roster roster = service.roster(guild, USER);

        assertEquals("Actor.pc", roster.active());
        assertEquals(2, roster.owned().size());
        verify(core, times(1)).getOwnedActors(guild, FOUNDRY_USER);
    }

    @Test
    void forgetClearsTheStoredChoiceAndTheAnswerFromTheWorld() throws Exception {
        when(core.getUsers(guild)).thenReturn(json("[{\"id\":\"f1\",\"character\":\"Actor.assigned\"}]"));
        service.uuid(guild, USER);
        when(mappings.findActiveActorUuid("g1", "c1", USER)).thenReturn(Optional.of("Actor.gone"));

        service.forget(guild, USER, "Actor.gone");
        when(mappings.findActiveActorUuid("g1", "c1", USER)).thenReturn(Optional.empty());

        assertEquals("Actor.assigned", service.uuid(guild, USER));
        verify(mappings).clearActiveActor("g1", "c1", USER);
        verify(core, times(2)).getUsers(guild);
    }

    @Test
    void aFailedReadWithNoOwnedActorThrows() {
        when(core.getUsers(guild)).thenThrow(new RelayException("Foundry is offline"));
        when(core.getOwnedActors(guild, FOUNDRY_USER)).thenThrow(new RelayException("Foundry is offline"));

        assertThrows(RelayException.class, () -> service.uuid(guild, USER));
    }

    @Test
    void aWorldThatGivesNoAnswerCostsOneRelayCall() {
        when(core.getUsers(guild)).thenThrow(new RelayException("Request timed out", 408, true));

        assertThrows(RelayException.class, () -> service.uuid(guild, USER));
        verify(core, never()).getOwnedActors(any(), anyString());
    }

    @Test
    void aRefusedReadOfTheUsersStillReadsTheOwnedActors() throws Exception {
        when(core.getUsers(guild)).thenThrow(new RelayException("Forbidden", 403, true));
        when(core.getOwnedActors(guild, FOUNDRY_USER)).thenReturn(json("""
            {"results":[{"uuid":"Actor.owned","type":"character"}]}"""));

        assertEquals("Actor.owned", service.uuid(guild, USER));
    }
}
