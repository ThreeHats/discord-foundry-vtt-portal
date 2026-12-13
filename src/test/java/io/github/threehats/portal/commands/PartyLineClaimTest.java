package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryDnd5eClient;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A roster row reads the sheet with the Foundry user id as the claim, never the user name. */
class PartyLineClaimTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void theClaimIsTheUserId() throws Exception {
        GuildConfig guild = new GuildConfig();
        guild.guildId = "900";
        guild.clientId = "client-a";

        PartyCommands party = new PartyCommands();
        party.coreClient = mock(FoundryCoreClient.class);
        party.dnd5eClient = mock(FoundryDnd5eClient.class);
        party.userMappingRepo = mock(UserMappingRepository.class);
        party.readers = Runnable::run;
        when(party.coreClient.usersOrEmpty(eq(guild), any())).thenReturn(List.of(MAPPER.readTree("""
            {"id": "u-alice", "name": "alice", "role": 1, "character": "Actor.vex"}""")));
        when(party.userMappingRepo.findVerifiedInWorld("900", "client-a")).thenReturn(List.of());
        when(party.dnd5eClient.getActorDetails(any(), anyString(), anyString(), any())).thenReturn(MAPPER.readTree("""
            {"data": {"stats": {"name": "Vex", "hp": {"value": 7, "max": 10}}}}"""));

        List<PartyCommands.Row> rows = party.roster(guild);

        assertEquals(1, rows.size());
        assertEquals("u-alice", rows.get(0).member().userId());
        assertEquals("Vex", rows.get(0).name());
        verify(party.dnd5eClient).getActorDetails(eq(guild), eq("Actor.vex"), eq("u-alice"), any());
        verify(party.dnd5eClient, never()).getActorDetails(any(), anyString(), eq("alice"), any());
    }
}
