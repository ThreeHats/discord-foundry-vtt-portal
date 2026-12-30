package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.BotSelectInteraction;
import io.github.threehats.portal.menu.Picker;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.InteractionWorld;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryServers;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.service.GuildContextService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.selections.SelectMenu;
import net.dv8tion.jda.api.components.selections.SelectOption;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.entities.MessageEmbed;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** A private world picker. It never changes the shared relay connection or streams. */
@ApplicationScoped
public class SwitchWorldCommand {
    public static final String PICK = "switch-world:";
    private static final String RETRY = "Run `/switch-world` again to see the active worlds.";

    @Inject GuildContextService context;
    @Inject GuildConfigRepository guilds;
    @Inject InteractionWorld world;
    @Inject FoundryCoreClient core;
    @Inject FoundryServers servers;
    @Inject SheetHub sheets;

    private record Choice(String clientId, String label, String value) {}

    /** Use the filtered relay list both when opening the menu and when accepting a click. */
    private List<Choice> online(GuildConfig guild) {
        List<Choice> result = new ArrayList<>();
        for (JsonNode client : core.getClients(guild)) {
            String id = SetupCommands.clientIdOf(client);
            if (!client.path("isOnline").asBoolean(false) || id == null || id.isBlank()) continue;
            String title = client.path("worldTitle").asText("");
            if (title.isBlank()) title = client.path("worldId").asText("");
            if (title.isBlank()) title = id;
            String name = client.path("customName").asText("");
            String label = servers.restricted() ? servers.label(client)
                : name.isBlank() || name.equals(title) ? title : name + " / " + title;
            // A client ID can exceed Discord's option limit. A different world must invalidate the option.
            String identity = id + "\n" + client.path("worldId").asText(title);
            String value = UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)).toString();
            result.add(new Choice(id, Picker.trim(label.isBlank() ? title : label), value));
        }
        return result;
    }

    public void show(BotInteraction event) {
        GuildConfig guild = context.resolve(event).orElse(null);
        if (guild == null) return;
        event.deferReply(true).queue();
        String member = GuildContextService.discordUserId(event);
        try {
            List<Choice> choices = online(guild);
            if (choices.isEmpty()) {
                event.getHook().sendEphemeral(EmbedFactory.error("No active worlds",
                    "No allowed Foundry world is online. Try again when a world is running."));
                return;
            }
            int size = SelectMenu.OPTIONS_MAX_AMOUNT;
            for (int start = 0; start < choices.size(); start += size) {
                var menu = StringSelectMenu.create(PICK + guild.guildId + ":" + member)
                    .setPlaceholder("Choose an active Foundry world");
                for (Choice choice : choices.subList(start, Math.min(start + size, choices.size()))) {
                    boolean current = choice.clientId().equals(guild.clientId);
                    menu.addOptions(SelectOption.of(choice.label(), choice.value()).withDefault(current)
                        .withDescription(Picker.trim((current ? "Current world / " : "") + choice.clientId())));
                }
                event.getHook().sendMessageEmbeds(EmbedFactory.base("Switch world", EmbedFactory.COLOR_NORMAL)
                        .setDescription("Only your commands change here. Other players and shared channels keep their world.")
                        .build())
                    .addComponents(ActionRow.of(menu.build())).setEphemeral(true).queue();
            }
        } catch (RelayException e) {
            event.getHook().sendEphemeral(EmbedFactory.error("Worlds not readable", Texts.FOUNDRY_UNREACHABLE));
        }
    }

    public void pick(BotSelectInteraction event) {
        if (event.getGuild() == null || event.getUser() == null || event.getValues().size() != 1
                || !event.getComponentId().equals(PICK + event.getGuild().getId() + ":" + event.getUser().getId())) {
            event.replyEphemeral(EmbedFactory.error("Invalid world menu", RETRY));
            return;
        }
        event.deferEdit();
        String member = event.getUser().getId();
        GuildConfig guild = guilds.findShared(event.getGuild().getId()).orElse(null);
        if (guild == null) {
            finish(event, EmbedFactory.error("No relay", Texts.NO_RELAY));
            return;
        }
        Choice choice;
        GuildConfig chosen;
        try {
            choice = online(guild).stream().filter(c -> c.value().equals(event.getValues().getFirst()))
                .findFirst().orElse(null);
            chosen = choice == null ? null : world.choose(guild, member, choice.clientId(), event.interactionId());
        } catch (RelayException e) {
            finish(event, EmbedFactory.error("Worlds not readable", Texts.FOUNDRY_UNREACHABLE));
            return;
        }
        if (chosen == null || chosen.clientId == null) {
            finish(event, EmbedFactory.error("World unavailable", RETRY));
            return;
        }

        String message = "Your commands here now use **" + choice.label() + "**. ";
        if (context.callerLink(chosen, member, true).filter(link -> link.valid()).isEmpty()) {
            finish(event, EmbedFactory.success("World selected",
                message + "Run `/link` in this world to access your characters."));
            return;
        }
        List<SelectOption> actors = sheets.ownedOptions(chosen, member);
        finish(event, EmbedFactory.success("World selected", message + (actors.isEmpty()
            ? "No characters are available. Run `/sheet` to check your character."
            : "Choose a character below or run `/sheet`.")));
        if (!actors.isEmpty()) {
            // A fresh message is newer than the switch, unlike the menu that opened it.
            event.getHook().sendMessageEmbeds(EmbedFactory.base("Your characters in " + choice.label(),
                    EmbedFactory.COLOR_NORMAL).build())
                .addComponents(ActionRow.of(StringSelectMenu.create("sheet:actor")
                    .setPlaceholder("Choose a character").addOptions(actors).build()))
                .setEphemeral(true).queue();
        }
    }

    private void finish(BotSelectInteraction event, MessageEmbed result) {
        event.getHook().editOriginal(List.of(), result).queue();
    }
}
