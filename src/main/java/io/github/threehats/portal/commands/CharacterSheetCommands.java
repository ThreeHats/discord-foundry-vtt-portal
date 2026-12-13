package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.RelayText;
import io.github.threehats.portal.format.RollFormatter;
import io.github.threehats.portal.format.RollPost;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.BotButtonInteraction;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.BotSelectInteraction;
import io.github.threehats.portal.interaction.SyntheticInteraction;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryDnd5eClient;
import io.github.threehats.portal.relay.FoundryEncounterClient;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.service.LinkLookup;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.jboss.logging.Logger;

import java.util.Optional;

/**
 * Answers the ability check and saving throw selects and the initiative, death save and rest
 * buttons of the {@code /sheet} panel: the {@code sheet:check}, {@code sheet:save},
 * {@code sheet:initiative}, {@code sheet:deathsave} and {@code sheet:rest} ids that
 * {@link io.github.threehats.portal.format.CharacterSheetBuilder} draws.
 *
 * <p>The sheet messages of the actor channel sit in one shared channel, thus every reader
 * sees the controls of every character. The {@code /sheet} panel is private, but its ids come
 * back from the client. The actor uuid in a component id is therefore not proof of ownership. Each
 * handler sends the reader's own Foundry user id with the call, and the Foundry module then
 * applies its own permission check. A call without that claim runs with GM authority, thus a
 * reader with no linked Foundry user gets a refusal and no relay call.
 */
@ApplicationScoped
public class CharacterSheetCommands {

    private static final Logger log = Logger.getLogger(CharacterSheetCommands.class);
    private static final String INITIATIVE = "Initiative";
    static final String UNKNOWN_CONTROL = "The bot does not know this control. Open `/sheet` again.";

    @Inject GuildConfigRepository guildConfigRepo;
    @Inject FoundryDnd5eClient dnd5eClient;
    @Inject FoundryEncounterClient encounterClient;
    @Inject FoundryCoreClient coreClient;
    @Inject DiscordBotService botService;
    @Inject LinkLookup links;

    public void handleSelect(BotSelectInteraction event) {
        String componentId = event.getComponentId();
        String[] parts = componentId.split(":", 3);
        if (parts.length < 3) return;
        String action    = parts[1];
        String actorUuid = parts[2];

        String ability = event.getValues().isEmpty() ? null : event.getValues().get(0);
        if (ability == null) return;

        String guildId = event.getGuild() != null ? event.getGuild().getId() : null;
        if (guildId == null) return;

        String discordUserId = event.getMember() == null ? null : event.getMember().getId();

        Optional<GuildConfig> guildOpt = guildConfigRepo.findByGuildId(guildId);
        event.deferEdit();
        if (guildOpt.isEmpty()) {
            event.getHook().sendEphemeral(EmbedFactory.error("No relay", Texts.NO_RELAY));
            return;
        }

        GuildConfig guild = guildOpt.get();
        String foundryUserId = discordUserId == null ? null
                : links.find(guild, discordUserId).orElse(null);
        if (foundryUserId == null) {
            event.getHook().sendEphemeral(EmbedFactory.error("No link", Texts.NO_LINK));
            return;
        }

        try {
            JsonNode result;
            String label;
            if ("check".equals(action)) {
                result = dnd5eClient.abilityCheck(guild, actorUuid, ability, null, foundryUserId);
                label = ability.toUpperCase() + " check";
            } else if ("save".equals(action)) {
                result = dnd5eClient.abilitySave(guild, actorUuid, ability, null, foundryUserId);
                label = ability.toUpperCase() + " save";
            } else {
                event.getHook().sendEphemeral(EmbedFactory.error("Unknown control", UNKNOWN_CONTROL));
                return;
            }
            MessageEmbed embed = buildRollEmbed(result, label);
            RollPost.postOrReply(guild, botService.getJda(), embed, event.getHook());
        } catch (Exception e) {
            log.warnf("Sheet %s failed for %s: %s", action, actorUuid, e.getMessage());
            event.getHook().sendEphemeral(EmbedFactory.error("Roll failed", relayText(e)));
        }
    }

    public void handleButton(BotButtonInteraction event) {
        String componentId = event.getComponentId();
        String withoutPrefix = componentId.substring("sheet:".length());
        int firstColon = withoutPrefix.indexOf(':');
        if (firstColon < 0) return;
        String action    = withoutPrefix.substring(0, firstColon);
        String remainder = withoutPrefix.substring(firstColon + 1);
        run(SyntheticInteraction.from(event)
            .acknowledgeWith(event::deferEdit).ephemeral().build(), action, remainder);
    }

    /**
     * Runs one sheet control.
     *
     * <p>A click on the panel and an {@code action} choice of {@code /sheet} or {@code /do}
     * both arrive here. The interaction acknowledges itself on the first call, so a click
     * edits the panel and a command fills its own answer.
     *
     * @param action    one of {@code initiative}, {@code deathsave} and {@code rest}
     * @param remainder the actor uuid, or {@code short:uuid} or {@code long:uuid} for a rest
     */
    public void run(BotInteraction event, String action, String remainder) {
        String guildId = event.getGuild() != null ? event.getGuild().getId() : null;
        if (guildId == null) return;

        String discordUserId = event.getMember() == null ? null : event.getMember().getId();

        Optional<GuildConfig> guildOpt = guildConfigRepo.findByGuildId(guildId);
        event.deferReply(true).queue();
        if (guildOpt.isEmpty()) {
            event.getHook().sendMessageEmbeds(EmbedFactory.error("No relay", Texts.NO_RELAY)).queue();
            return;
        }
        GuildConfig guild = guildOpt.get();

        String foundryUserId = discordUserId == null ? null
                : links.find(guild, discordUserId).orElse(null);
        if (foundryUserId == null) {
            event.getHook().sendMessageEmbeds(EmbedFactory.error("No link", Texts.NO_LINK)).queue();
            return;
        }

        try {
            switch (action) {
                case "initiative" -> RollPost.postOrReply(guild, botService.getJda(),
                    rollInitiative(guild, remainder, foundryUserId), event.getHook());
                case "deathsave" -> {
                    JsonNode result = dnd5eClient.deathSave(guild, remainder, foundryUserId);
                    if (!RollFormatter.hasRoll(FoundryRelayClient.unwrap(result))) {
                        // dnd5e rolls no death save for a character above 0 HP.
                        event.getHook().sendMessageEmbeds(EmbedFactory.error("No death save",
                            "A character makes a death save only at 0 HP.")).queue();
                        return;
                    }
                    RollPost.postOrReply(guild, botService.getJda(), buildRollEmbed(result, "Death save"), event.getHook());
                }
                case "rest" -> {
                    int restColon = remainder.indexOf(':');
                    String restType  = restColon >= 0 ? remainder.substring(0, restColon)  : remainder;
                    String actorUuid = restColon >= 0 ? remainder.substring(restColon + 1) : remainder;
                    boolean isShort = "short".equals(restType);
                    if (isShort) {
                        dnd5eClient.shortRest(guild, actorUuid, foundryUserId);
                    } else {
                        dnd5eClient.longRest(guild, actorUuid, foundryUserId);
                    }
                    event.getHook().sendMessageEmbeds(
                        restDone(guild, actorUuid, isShort ? "short" : "long", foundryUserId)).queue();
                }
                // The interaction is acknowledged, thus it needs an answer.
                default -> event.getHook().sendMessageEmbeds(
                    EmbedFactory.error("Unknown control", UNKNOWN_CONTROL)).queue();
            }
        } catch (Exception e) {
            log.warnf("Sheet button %s failed: %s", action, e.getMessage());
            event.getHook().sendMessageEmbeds(
                EmbedFactory.error("Action failed", relayText(e))
            ).queue();
        }
    }

    /**
     * The green card after a rest, with the name of the character as the heal and damage cards
     * show it. The rest is already done, so a failed name read gives "Character" and not an
     * error.
     */
    private MessageEmbed restDone(GuildConfig guild, String actorUuid, String length, String foundryUserId) {
        String name;
        try {
            JsonNode stats = FoundryRelayClient.unwrap(dnd5eClient.getActorStats(guild, actorUuid, foundryUserId))
                .path("stats");
            name = EmbedFactory.text(stats, "name", "Character");
        } catch (RuntimeException e) {
            log.debugf("Name read after a rest failed for %s: %s", actorUuid, e.getMessage());
            name = "Character";
        }
        return EmbedFactory.success(name, "**" + name + "** took a " + length + " rest.");
    }

    /**
     * Rolls the initiative of the character with the same bonus as the "Init" line of the sheet.
     *
     * <p>When the current encounter holds the character, Foundry rolls for the combatant and
     * the encounter gets the value. Outside an encounter, the bot rolls 1d20 plus the
     * initiative total of the character.
     */
    private MessageEmbed rollInitiative(GuildConfig guild, String actorUuid, String foundryUserId) {
        Combatant combatant = combatantOf(guild, actorUuid, foundryUserId);
        if (combatant != null) {
            JsonNode answer = encounterClient.rerollInitiative(guild, combatant.encounterId(), combatant.id(), foundryUserId)
                .path("combatant");
            String name = answer.path("name").asText("The character");
            return EmbedFactory.base(INITIATIVE, EmbedFactory.COLOR_NORMAL)
                .setDescription("The initiative of **" + name + "** in the encounter is now **"
                    + EncounterCommands.initiative(answer.path("initiative")) + "**.")
                .build();
        }
        JsonNode stats = FoundryRelayClient.unwrap(dnd5eClient.getActorStats(guild, actorUuid, foundryUserId))
            .path("stats");
        JsonNode result = coreClient.roll(guild, initiativeFormula(EmbedFactory.asInt(stats, "initBonus", 0)),
            INITIATIVE, RollPost.streamPosts(guild), foundryUserId);
        return buildRollEmbed(result, INITIATIVE);
    }

    private record Combatant(String encounterId, String id) {}

    /** The combatant of the character in the current encounter, or null. */
    private Combatant combatantOf(GuildConfig guild, String actorUuid, String foundryUserId) {
        JsonNode encounters = FoundryRelayClient.unwrap(encounterClient.listEncounters(guild, foundryUserId));
        for (JsonNode encounter : encounters) {
            if (!EncounterCommands.isCurrent(encounter)) continue;
            for (JsonNode c : encounter.path("combatants")) {
                if (actorUuid.equals(c.path("actorUuid").asText(""))) {
                    return new Combatant(encounter.path("id").asText(), c.path("id").asText());
                }
            }
        }
        return null;
    }

    /** {@code 1d20 + 4}, {@code 1d20 - 1}: the d20 and the initiative total of the sheet. */
    static String initiativeFormula(int bonus) {
        return "1d20 " + (bonus < 0 ? "- " : "+ ") + Math.abs(bonus);
    }

    private MessageEmbed buildRollEmbed(JsonNode result, String label) {
        if (result == null) return EmbedFactory.error("Roll failed", "The relay gave no result.");
        JsonNode roll = result.path("data");
        if (roll.isMissingNode()) roll = result;
        return RollFormatter.formatRoll(roll, label, null);
    }

    /** The relay reason, when the body reads as a sentence. See {@link RelayText}. */
    private static String relayText(Exception failure) {
        return RelayText.reasonOr(failure, "The relay refused the action.");
    }
}
