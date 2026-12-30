package io.github.threehats.portal.bot;

import io.github.threehats.portal.commands.DoCommand;
import net.dv8tion.jda.api.interactions.InteractionContextType;
import net.dv8tion.jda.api.interactions.commands.build.CommandData;
import net.dv8tion.jda.api.interactions.commands.build.OptionData;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import net.dv8tion.jda.api.requests.GatewayIntent;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class CommandRegistrationTest {

    @Test
    void everyCommandWorksOnlyInAServer() {
        List<CommandData> commands = DiscordBotService.buildCommands();
        assertFalse(commands.isEmpty());
        for (CommandData command : commands) {
            assertEquals(Set.of(InteractionContextType.GUILD), command.getContexts(), command.getName());
        }
    }

    @Test
    void switchOpensAWorldPickerWithoutRequiringAnId() {
        SlashCommandData command = (SlashCommandData) DiscordBotService.buildCommands().stream()
            .filter(data -> data.getName().equals("switch-world")).findFirst().orElseThrow();
        assertEquals(List.of(), command.getOptions());
    }

    @Test
    void everyCommandNameIsUnique() {
        List<CommandData> commands = DiscordBotService.buildCommands();
        assertEquals(commands.size(), commands.stream().map(CommandData::getName).distinct().count());
    }

    /** A privileged intent is a setup step for the operator, thus the bot asks only for the one that it reads. */
    @Test
    void theBotAsksOnlyForTheIntentsThatItUses() {
        assertEquals(Set.of(GatewayIntent.GUILD_MESSAGES, GatewayIntent.MESSAGE_CONTENT),
            DiscordBotService.INTENTS);
    }

    /** The typed text goes into the answer card, thus Discord must cut it before the bot gets it. */
    @Test
    void eachActionOptionHasALengthLimit() {
        int found = 0;
        for (CommandData command : DiscordBotService.buildCommands()) {
            for (OptionData option : ((SlashCommandData) command).getOptions()) {
                if (!DoCommand.OPTION.equals(option.getName())) continue;
                found++;
                assertEquals(100, option.getMaxLength(), command.getName());
            }
        }
        // The seven hubs and /do.
        assertEquals(8, found);
    }
}
