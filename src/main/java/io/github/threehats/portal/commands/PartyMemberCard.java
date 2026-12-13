package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.format.RelayText;
import io.github.threehats.portal.interaction.BotButtonInteraction;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.BotModalInteraction;
import io.github.threehats.portal.interaction.BotSelectInteraction;
import io.github.threehats.portal.interaction.ComponentView;
import io.github.threehats.portal.interaction.SyntheticInteraction;
import io.github.threehats.portal.menu.LocalModals;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.menu.Picker;
import io.github.threehats.portal.menu.feed.ChoiceListSource;
import io.github.threehats.portal.menu.feed.RelayJson;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryDnd5eClient;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.container.Container;
import net.dv8tion.jda.api.components.container.ContainerChildComponent;
import net.dv8tion.jda.api.components.selections.SelectMenu;
import net.dv8tion.jda.api.components.selections.SelectOption;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.components.textdisplay.TextDisplay;
import net.dv8tion.jda.api.components.textinput.TextInputStyle;
import net.dv8tion.jda.api.modals.Modal;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The member card of {@code /party}: the GM edits of one player character.
 *
 * <p>A GM picks a member in the select under the roster. The card shows the name, the hit
 * points, the experience and the effects of that character, with Damage / Heal, Award
 * experience, and a select each to apply a condition and to remove one. Each change runs as
 * the Foundry user of the GM, and then the roster draws in place of the card.
 *
 * <ul>
 *   <li>{@code party:member}: the member select. The value of an option is an actor uuid</li>
 *   <li>{@code party:member:dmg|xp:{uuid}}: the buttons of the card, and their forms</li>
 *   <li>{@code party:member:add|rm:{uuid}}: the condition selects of the card</li>
 * </ul>
 */
@ApplicationScoped
public class PartyMemberCard {

    /** The member select, and the first part of every id that this class owns. */
    public static final String PREFIX = "party:member";

    static final String DAMAGE = "dmg";
    static final String EXPERIENCE = "xp";
    static final String APPLY = "add";
    static final String REMOVE = "rm";

    static final String AWARD = "Award experience";
    static final String XP_FIELD = "experience";
    static final String FAILED = "The world did not accept the change.";

    @Inject GuildContextService guildCtx;
    @Inject LinkLookup links;
    @Inject HubNavigation hubs;
    @Inject FoundryCoreClient coreClient;
    @Inject FoundryDnd5eClient dnd5eClient;
    @Inject ChoiceListSource choices;
    @Inject PartyCommands party;

    /** The member select under the roster, or null when the roster holds no member. */
    static StringSelectMenu memberSelect(List<PartyCommands.Row> rows) {
        List<SelectOption> options = new ArrayList<>();
        for (PartyCommands.Row row : rows) {
            if (options.size() == SelectMenu.OPTIONS_MAX_AMOUNT) break;
            String user = row.member().userName();
            options.add(SelectOption.of(Picker.trim(row.name() == null ? user : row.name()),
                row.member().actorUuid()).withDescription(Picker.trim(user)));
        }
        if (options.isEmpty()) return null;
        return StringSelectMenu.create(PREFIX)
            .setPlaceholder("Member: Damage / Heal, experience, conditions…").addOptions(options).build();
    }

    // ------------------------------------------------------------------ card

    /**
     * The card of one character.
     *
     * @param actor    the actor document
     * @param effects  the active effects of the actor
     * @param statuses the conditions that the world offers
     */
    static ComponentView card(String actorUuid, JsonNode actor, JsonNode effects, List<Modals.Choice> statuses) {
        JsonNode system = actor.path("system");
        JsonNode hp = system.path("attributes").path("hp");
        String bar = EmbedFactory.hpBar(hp.path("value").asInt(0), hp.path("max").asInt(0));
        JsonNode xp = system.path("details").path("xp");
        int xpMax = xp.path("max").asInt(0);
        if (xpMax <= 0) xpMax = nextLevelXp(xp.path("value").asInt(0));

        List<String> effectNames = new ArrayList<>();
        List<SelectOption> removable = new ArrayList<>();
        for (JsonNode effect : effects) {
            String id = RelayJson.text(effect, "id", "_id");
            String name = RelayJson.text(effect, "name", "label");
            if (id == null || name == null) continue;
            effectNames.add(name);
            if (removable.size() < SelectMenu.OPTIONS_MAX_AMOUNT) {
                removable.add(SelectOption.of(Picker.trim(name), id));
            }
        }

        StringBuilder text = new StringBuilder("### ").append(actor.path("name").asText("Character"))
            .append('\n').append(bar.isEmpty() ? "No hit points" : bar)
            .append("\nExperience: ").append(xp.path("value").asInt(0))
            .append(xpMax > 0 ? " / " + xpMax : "")
            .append('\n').append(effectNames.isEmpty() ? "No conditions or effects."
                : "Conditions and effects: " + String.join(", ", effectNames));

        List<ContainerChildComponent> children = new ArrayList<>();
        children.add(TextDisplay.of(text.toString()));
        children.add(ActionRow.of(
            Button.primary(id(DAMAGE, actorUuid), HitPointChange.TITLE),
            Button.secondary(id(EXPERIENCE, actorUuid), AWARD)));
        List<SelectOption> apply = new ArrayList<>();
        for (Modals.Choice status : commonFirst(statuses)) {
            if (apply.size() == SelectMenu.OPTIONS_MAX_AMOUNT) break;
            apply.add(SelectOption.of(Picker.trim(status.label()), status.value()));
        }
        if (!apply.isEmpty()) {
            children.add(ActionRow.of(StringSelectMenu.create(id(APPLY, actorUuid))
                .setPlaceholder("Apply a condition…").addOptions(apply).build()));
        }
        if (!removable.isEmpty()) {
            children.add(ActionRow.of(StringSelectMenu.create(id(REMOVE, actorUuid))
                .setPlaceholder("Remove a condition or an effect…").addOptions(removable).build()));
        }
        return ComponentView.of(Container.of(children).withAccentColor(EmbedFactory.COLOR_NORMAL));
    }

    /**
     * The 5e experience for the next level. dnd5e derives {@code xp.max} at run time, and the
     * relay sends the stored document, which does not hold it. 0 above level 20.
     */
    static int nextLevelXp(int xp) {
        for (int threshold : XP_LEVELS) {
            if (xp < threshold) return threshold;
        }
        return 0;
    }

    private static final int[] XP_LEVELS = {300, 900, 2700, 6500, 14000, 23000, 34000, 48000, 64000,
        85000, 100000, 120000, 140000, 165000, 195000, 225000, 265000, 305000, 355000};

    /** The conditions of the 5e rules. A select holds 25 options, so these come first. */
    private static final List<String> COMMON = List.of("blinded", "charmed", "deafened", "exhaustion",
        "frightened", "grappled", "incapacitated", "invisible", "paralyzed", "petrified", "poisoned",
        "prone", "restrained", "stunned", "unconscious", "dead", "concentrating", "dodging", "hiding");

    static List<Modals.Choice> commonFirst(List<Modals.Choice> statuses) {
        List<Modals.Choice> common = new ArrayList<>();
        List<Modals.Choice> rest = new ArrayList<>();
        for (Modals.Choice status : statuses) {
            (COMMON.contains(status.value()) ? common : rest).add(status);
        }
        common.sort(java.util.Comparator.comparingInt(c -> COMMON.indexOf(c.value())));
        common.addAll(rest);
        return common;
    }

    static String id(String control, String actorUuid) {
        return PREFIX + ":" + control + ":" + actorUuid;
    }

    static Modal experienceForm(String actorUuid) {
        return Modal.create(id(EXPERIENCE, actorUuid), AWARD)
            .addComponents(Modals.field(XP_FIELD, "Experience", TextInputStyle.SHORT, true, 7)
                .withDescription("A negative number takes experience away. Example: 300"))
            .build();
    }

    // -------------------------------------------------------------- controls

    /** Sends the member select as a private message, for {@code /do} and {@code /party action:}. */
    public void ask(BotInteraction event) {
        Optional<GuildConfig> guildOpt = guildCtx.resolve(event);
        if (guildOpt.isEmpty() || !guildCtx.requireFoundryGm(event)) return;
        event.deferReply(true).queue();
        StringSelectMenu select = memberSelect(party.roster(guildOpt.get()));
        if (select == null) {
            event.getHook().sendEphemeral(EmbedFactory.error("No members", PartyCommands.NO_MEMBERS));
            return;
        }
        event.getHook().sendComponents(ComponentView.of(Container.of(List.of(
            TextDisplay.of("### Member\nChoose a member of the party."), ActionRow.of(select)))
            .withAccentColor(EmbedFactory.COLOR_NORMAL))).setEphemeral(true).queue();
    }

    /** Opens the card of the chosen member, or applies or removes a condition from a card. */
    public void handleSelect(BotSelectInteraction event) {
        BotInteraction as = SyntheticInteraction.from(event)
            .acknowledgeWith(event::deferEdit).build();
        Optional<GuildConfig> guildOpt = guildCtx.resolve(as);
        if (guildOpt.isEmpty() || !guildCtx.requireFoundryGm(as)) return;
        GuildConfig guild = guildOpt.get();
        as.deferReply(true).queue();
        if (event.getValues().isEmpty()) return;
        String value = event.getValues().get(0);
        // A call with no user id has the authority of the key, thus an empty link stops here.
        String gmUser = links.require(guild, as).orElse(null);
        if (gmUser == null) return;

        if (event.getComponentId().equals(PREFIX)) {
            try {
                as.getHook().sendComponents(read(guild, value, as, gmUser)).setEphemeral(true).queue();
            } catch (RuntimeException e) {
                as.getHook().sendEphemeral(EmbedFactory.error("Character not readable",
                    RelayText.reasonOr(e, "The bot could not read this character.")));
            }
            return;
        }
        String[] parts = control(event.getComponentId());
        if (parts == null) return;
        try {
            if (APPLY.equals(parts[0])) {
                coreClient.addEffect(guild, parts[1], value, gmUser);
            } else if (REMOVE.equals(parts[0])) {
                coreClient.removeEffect(guild, parts[1], value, gmUser);
            } else {
                return;
            }
        } catch (RuntimeException e) {
            as.getHook().sendEphemeral(EmbedFactory.error("Change refused", RelayText.reasonOr(e, FAILED)));
            return;
        }
        hubs.refresh(as, MenuHub.PARTY);
    }

    /** Opens the form of Damage / Heal or Award experience. */
    public void handleButton(BotButtonInteraction event) {
        String[] parts = control(event.getComponentId());
        if (parts != null && DAMAGE.equals(parts[0])) {
            event.openModal(HitPointChange.form(event.getComponentId()));
        } else if (parts != null && EXPERIENCE.equals(parts[0])) {
            event.openModal(experienceForm(parts[1]));
        } else {
            event.deferEdit();
        }
    }

    /** Applies a form of the card, and then draws the roster in place of the card. */
    public void handleModal(BotModalInteraction event) {
        String[] parts = control(event.getModalId());
        BotInteraction as = SyntheticInteraction.from(event).ephemeral().build();
        Optional<GuildConfig> guildOpt = guildCtx.resolve(as);
        LocalModals.acknowledge(event);
        if (parts == null || guildOpt.isEmpty() || !guildCtx.requireFoundryGm(as)) return;
        GuildConfig guild = guildOpt.get();
        boolean damage = DAMAGE.equals(parts[0]);
        if (!damage && !EXPERIENCE.equals(parts[0])) return;
        String title = damage ? HitPointChange.TITLE : AWARD;
        Integer amount = HitPointChange.wholeNumber(event.getValue(damage ? HitPointChange.FIELD : XP_FIELD));
        if (amount == null) {
            as.getHook().sendEphemeral(EmbedFactory.error(title,
                damage ? HitPointChange.NOT_WHOLE : "The experience needs a whole number."));
            return;
        }
        String gmUser = links.require(guild, as).orElse(null);
        if (gmUser == null) return;
        try {
            if (damage) {
                HitPointChange.apply(coreClient, guild, parts[1], amount, gmUser);
            } else {
                dnd5eClient.modifyExperience(guild, parts[1], amount, gmUser);
            }
        } catch (RuntimeException e) {
            as.getHook().sendEphemeral(EmbedFactory.error(title, RelayText.reasonOr(e, FAILED)));
            return;
        }
        hubs.refresh(as, MenuHub.PARTY);
    }

    // ----------------------------------------------------------------- reads

    private ComponentView read(GuildConfig guild, String actorUuid, BotInteraction as, String gmUser) {
        JsonNode actor = FoundryRelayClient.unwrap(coreClient.getEntity(guild, actorUuid, gmUser));
        JsonNode effects = coreClient.getEffects(guild, actorUuid, gmUser);
        List<Modals.Choice> statuses = choices.resolve(ChoiceListSource.STATUSES,
            MenuContext.of(guild.guildId, GuildContextService.discordUserId(as), gmUser, true));
        return card(actorUuid, actor, effects, statuses);
    }

    /** The control and the actor uuid of a card id, or null when the id is not one. */
    private static String[] control(String id) {
        if (!id.startsWith(PREFIX + ":")) return null;
        String[] parts = id.substring(PREFIX.length() + 1).split(":", 2);
        return parts.length == 2 && !parts[1].isBlank() ? parts : null;
    }
}
