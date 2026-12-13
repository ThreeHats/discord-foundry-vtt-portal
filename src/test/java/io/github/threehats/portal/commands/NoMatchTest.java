package io.github.threehats.portal.commands;

import io.github.threehats.portal.menu.CapabilitySearch;
import io.github.threehats.portal.menu.MenuHub;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** {@code /do} and each hub command answer a typed word that matches no action in the same way. */
class NoMatchTest {

    @Test
    void withNoNearMatchTheAnswerGivesTheNextStep() {
        MessageEmbed embed = HubNavigation.noMatch("No action matches `xyz`", "Type a word.", List.of());

        assertEquals("No action matches `xyz`", embed.getTitle());
        assertEquals("Type a word.", embed.getDescription());
    }

    @Test
    void aLongTypedTextIsCutBeforeItGoesIntoTheTitle() {
        String typed = "x".repeat(300);

        String ofDo = DoCommand.noMatch(List.of(), typed).getTitle();
        String ofHub = HubNavigation.noMatch(List.of(), MenuHub.SHEET, typed).getTitle();

        assertEquals("No action matches `" + "x".repeat(79) + "…`", ofDo);
        assertEquals("No action of /sheet matches `" + "x".repeat(79) + "…`", ofHub);
    }

    @Test
    void aBacktickInTheTypedTextDoesNotEndTheCodeSpan() {
        assertEquals("No action matches `ab`", DoCommand.noMatch(List.of(), " a`b ").getTitle());
    }

    @Test
    void nearMatchesShowAsAList() {
        MessageEmbed embed = HubNavigation.noMatch("No action matches `hel`", "Type a word.", List.of(
            new CapabilitySearch.Suggestion("Heal", "heal"),
            new CapabilitySearch.Suggestion("Help", "help")));

        assertEquals("Choose a row of the list that Discord shows while you type. These are close:\n"
            + "- Heal\n- Help", embed.getDescription());
    }
}
