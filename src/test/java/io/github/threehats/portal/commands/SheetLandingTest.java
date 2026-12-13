package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.menu.Navigator;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.service.ActiveActorService;
import io.github.threehats.portal.service.ActorLookupService;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.container.ContainerChildComponent;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The first block of {@code /sheet} for a user with no active character. */
class SheetLandingTest {

    private static final String USER = "111111111111111111";

    private final GuildConfig guild = new GuildConfig();
    private final MenuContext ctx = new MenuContext("900", USER, "f1", true, "dnd5e", Set.of(), false);
    private ActiveActorService activeActors;
    private SheetHub sheet;

    @BeforeEach
    void setUp() {
        guild.guildId = "900";
        ActorLookupService actorLookup = mock(ActorLookupService.class);
        when(actorLookup.getActorDetails(guild, USER)).thenReturn(null);
        when(actorLookup.noCharacter(guild, USER)).thenReturn(EmbedFactory.noCharacter("Gamemaster"));
        activeActors = mock(ActiveActorService.class);
        sheet = new SheetHub();
        sheet.actorLookup = actorLookup;
        sheet.activeActors = activeActors;
    }

    private static List<JsonNode> actors(String json) throws Exception {
        return List.copyOf(new ObjectMapper().readTree(json).findParents("uuid"));
    }

    private static StringSelectMenu picker(Navigator.LandingSource.Lead lead) {
        for (ContainerChildComponent child : lead.children()) {
            if (child instanceof ActionRow row && row.getComponents().get(0) instanceof StringSelectMenu menu) {
                return menu;
            }
        }
        return null;
    }

    @Test
    @DisplayName("a GM with no assigned character gets the character picker")
    void gmWithNoCharacterGetsThePicker() throws Exception {
        when(activeActors.roster(guild, USER)).thenReturn(new ActiveActorService.Roster(null, actors("""
            [{"uuid": "Actor.aaaaaaaaaaaaaaaa", "name": "Vala", "subType": "character"},
             {"uuid": "Actor.bbbbbbbbbbbbbbbb", "name": "Goblin", "subType": "npc"}]""")));

        StringSelectMenu menu = picker(sheet.block(guild, ctx));

        assertNotNull(menu, "the panel has no picker");
        assertEquals("sheet:actor", menu.getCustomId());
        assertEquals(List.of("Actor.aaaaaaaaaaaaaaaa"),
            menu.getOptions().stream().map(option -> option.getValue()).toList());
    }

    @Test
    @DisplayName("a user who owns no actor reads the refusal")
    void noActorKeepsTheRefusal() {
        when(activeActors.roster(guild, USER)).thenReturn(new ActiveActorService.Roster(null, List.of()));

        Navigator.LandingSource.Lead lead = sheet.block(guild, ctx);

        assertNull(picker(lead));
        assertEquals(2, lead.children().size());
    }
}
