package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.format.CharacterSheetBuilder;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.format.RollPost;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.BotButtonInteraction;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.BotModalInteraction;
import io.github.threehats.portal.interaction.BotSelectInteraction;
import io.github.threehats.portal.interaction.SyntheticInteraction;
import io.github.threehats.portal.menu.LocalAction;
import io.github.threehats.portal.menu.LocalModals;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.menu.Navigator;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.service.ActiveActorService;
import io.github.threehats.portal.service.ActorLookupService;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.container.ContainerChildComponent;
import net.dv8tion.jda.api.components.section.Section;
import net.dv8tion.jda.api.components.selections.SelectOption;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.components.separator.Separator;
import net.dv8tion.jda.api.components.textdisplay.TextDisplay;
import net.dv8tion.jda.api.components.textinput.TextInputStyle;
import net.dv8tion.jda.api.components.thumbnail.Thumbnail;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.modals.Modal;
import org.jboss.logging.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The {@code /sheet} hub.
 *
 * <p>The panel keeps the interactive character sheet: the portrait, the vitals, the ability
 * scores, the section select, the ability check and saving throw selects, the initiative,
 * death save and rest buttons, and the heal, damage and temporary hit point modals. The
 * sheet is the landing block of the menu engine, so one select for the other sheet actions
 * sits under it, in the same container.
 *
 * <p>A message with embeds holds five action rows at most. Components V2 holds 40
 * components in one tree, thus the sheet and the registry menu fit together and a new
 * control does not push out a different one.
 *
 * <p>The class owns these component ids:
 * <ul>
 *   <li>{@code sheet:sec:{uuid}}: the section select</li>
 *   <li>{@code sheet:actor}: the character picker</li>
 *   <li>{@code sheet:hpheal|hpdamage|hptemp:{uuid}}: the modal buttons</li>
 *   <li>{@code sheet:art}: the button and the form of Set portrait or token, which
 *       {@link CharacterArt} answers</li>
 *   <li>{@code sheet:give}: the Send currency button of the Inventory section, which opens
 *       the {@value #GIVE_CURRENCY_CAPABILITY} form of the menu engine</li>
 * </ul>
 * {@link CharacterSheetBuilder} supplies the check, save, initiative, death save and rest
 * controls, and {@link CharacterSheetCommands} answers them.
 *
 * <p>{@link #ACTIONS} declares every one of those controls for the search, thus {@code /do}
 * and {@code /sheet action:} reach Initiative, Short rest, Heal and each section of the
 * select. The declaration and the section select both come from {@link SheetSection}, so the
 * panel and the search can never hold different lists. {@link SheetSections} draws each
 * section, and this class changes the hit points.
 */
@ApplicationScoped
public class SheetHub implements HubNavigation.HubLanding, HubNavigation.HubLocal {

    private static final Logger log = Logger.getLogger(SheetHub.class);

    /** The first part of the local action id of a section of the sheet. */
    static final String SECTION = "sheet:section:";

    static final String INITIATIVE = "sheet:initiative";
    static final String DEATH_SAVE = "sheet:deathsave";
    static final String SHORT_REST = "sheet:rest:short";
    static final String LONG_REST = "sheet:rest:long";
    static final String HEAL = "sheet:hpheal";
    static final String DAMAGE = "sheet:hpdamage";
    static final String TEMP_HP = "sheet:hptemp";

    /** The Send currency button of the Inventory section. */
    static final String GIVE_CURRENCY = "sheet:give";

    /** The capability that the Send currency button opens. */
    static final String GIVE_CURRENCY_CAPABILITY = "post_dnd5e_transfer_currency";

    @Inject GuildContextService guildCtx;
    @Inject ActorLookupService actorLookup;
    @Inject ActiveActorService activeActors;
    @Inject LinkLookup links;
    @Inject FoundryCoreClient coreClient;
    @Inject HubNavigation hubs;
    @Inject SheetSections sections;
    @Inject CharacterSheetCommands characterSheet;
    @Inject CharacterArt characterArt;
    @Inject DiscordBotService botService;

    /** The sheet itself, which the section select carries as its first row. */
    private static final String OVERVIEW = "overview";

    /** The place of the uuid in a hit point modal id that names no character. */
    private static final String ACTIVE = "-";

    /** The character picker, which the section select carries as its last row. */
    private static final String SWITCH = "switch";

    /**
     * The controls of the panel, in the order that the panel draws them.
     *
     * <p>Every entry is open to a player: the panel acts on the character of the reader, and
     * the relay refuses a character that the Foundry user does not own.
     */
    public static final List<LocalAction> ACTIONS = actions();

    private static List<LocalAction> actions() {
        List<LocalAction> out = new ArrayList<>();
        out.add(sectionAction(OVERVIEW, "Overview"));
        for (SheetSection section : SheetSection.values()) {
            out.add(sectionAction(section.value, section.label));
        }
        out.add(action(SECTION + SWITCH, "Sections", "Switch character",
            "Chooses which of your characters the sheet shows."));
        out.add(action(INITIATIVE, "Rolls", "Initiative", "Rolls the initiative of your character."));
        out.add(action(DEATH_SAVE, "Rolls", "Death save", "Rolls a death saving throw."));
        out.add(action(SHORT_REST, "Rests", "Short rest", "Your character takes a short rest."));
        out.add(action(LONG_REST, "Rests", "Long rest", "Your character takes a long rest."));
        out.add(action(HEAL, "Hit points", hpLabel(HEAL), "Adds hit points to your character."));
        out.add(action(DAMAGE, "Hit points", hpLabel(DAMAGE), "Removes hit points from your character."));
        out.add(action(TEMP_HP, "Hit points", hpLabel(TEMP_HP), "Sets the temporary hit points of your character."));
        out.add(CharacterArt.ACTION);
        return List.copyOf(out);
    }

    private static LocalAction sectionAction(String value, String label) {
        return action(SECTION + value, "Sections", label, "Shows the "
            + Character.toLowerCase(label.charAt(0)) + label.substring(1) + " of your character.");
    }

    /** The label of a hit point control, on its button and on the title of its errors. */
    static String hpLabel(String control) {
        return switch (control) {
            case HEAL -> "Heal";
            case DAMAGE -> "Damage";
            case TEMP_HP -> "Temporary HP";
            default -> throw new IllegalArgumentException(control);
        };
    }

    private static LocalAction action(String id, String group, String label, String summary) {
        return new LocalAction(id, MenuHub.SHEET, group, label, AccessLevel.PLAYER, summary);
    }

    /** Opens the character panel as a private message. */
    public void showSheet(BotInteraction event) {
        hubs.open(event, MenuHub.SHEET);
    }

    // --------------------------------------------------------------- landing

    @Override
    public MenuHub hub() {
        return MenuHub.SHEET;
    }

    /**
     * The character sheet of the active character.
     *
     * <p>A user with no link reads how to get one. A user whose active character left the
     * world, or who has no active character but owns an actor, gets the character picker
     * instead of a dead end.
     */
    @Override
    public Navigator.LandingSource.Lead block(GuildConfig guild, MenuContext ctx) {
        String discordUserId = ctx.discordUserId();
        if (discordUserId == null) {
            return Navigator.LandingSource.Lead.none();
        }
        JsonNode actorData;
        try {
            actorData = loadActorData(guild, discordUserId);
        } catch (RelayException e) {
            log.infof("Could not load the sheet for Discord user %s: %s", discordUserId, e.getMessage());
            if (!ActorLookupService.isMissingActor(e)) {
                // The relay or the world did not answer. That says nothing about the
                // characters of the user.
                return Navigator.LandingSource.Lead.alone(List.<ContainerChildComponent>of(
                    TextDisplay.of("### Foundry is not reachable"),
                    TextDisplay.of(Texts.FOUNDRY_UNREACHABLE)),
                    EmbedFactory.COLOR_DANGER);
            }
            // The active character is not in the world any more. Offer the other characters
            // of the user instead of a dead end.
            return new Navigator.LandingSource.Lead(
                pickerBlock(ownedOptions(guild, discordUserId),
                    "The bot cannot find your character in the world. Choose another one."),
                EmbedFactory.COLOR_WARN);
        }
        if (actorData == null) {
            // A GM owns each actor, but Foundry assigns no character to a GM, thus the bot
            // makes no choice for a GM. The panel in this state has no section select and
            // thus no "Switch character" row. The picker is the only control that helps.
            List<SelectOption> options = ownedOptions(guild, discordUserId);
            if (!options.isEmpty()) {
                return new Navigator.LandingSource.Lead(
                    pickerBlock(options, "You have no active character. Choose one."),
                    EmbedFactory.COLOR_WARN);
            }
            MessageEmbed refusal = actorLookup.noCharacter(guild, discordUserId);
            return new Navigator.LandingSource.Lead(List.<ContainerChildComponent>of(
                TextDisplay.of("### " + refusal.getTitle()),
                TextDisplay.of(refusal.getDescription())),
                EmbedFactory.COLOR_DANGER);
        }
        return sheetBlock(actorData);
    }

    // -------------------------------------------------------------- controls

    public void handleSelect(BotSelectInteraction event) {
        String id = event.getComponentId();
        if (id.startsWith("sheet:actor")) { handleActorSelect(event); return; }
        if (id.startsWith("sheet:sec:")) { handleSectionSelect(event); return; }
    }

    private void handleSectionSelect(BotSelectInteraction event) {
        String value = event.getValues().isEmpty() ? OVERVIEW : event.getValues().get(0);
        BotInteraction as = SyntheticInteraction.from(event)
            .acknowledgeWith(event::deferEdit).modalsWith(event::openModal).build();
        String uuid = event.getComponentId().substring("sheet:sec:".length());
        if (!runSection(as, value, uuid)) {
            event.deferEdit();
        }
    }

    // ----------------------------------------------------------- declaration

    @Override
    public List<LocalAction> localActions() {
        return ACTIONS;
    }

    /**
     * Runs one control of the panel.
     *
     * <p>The same body answers a click, a row of the section select and an {@code action}
     * choice. A command names no character, so the run acts on the active character of the
     * reader, which is the character that the panel shows.
     */
    @Override
    public boolean runLocal(BotInteraction event, String actionId) {
        if (actionId == null) return false;
        if (actionId.startsWith(SECTION)) {
            return runSection(event, actionId.substring(SECTION.length()), null);
        }
        switch (actionId) {
            case HEAL, DAMAGE, TEMP_HP -> hpModal(event, actionId, null);
            case INITIATIVE -> sheetControl(event, "initiative", "");
            case DEATH_SAVE -> sheetControl(event, "deathsave", "");
            case SHORT_REST -> sheetControl(event, "rest", "short:");
            case LONG_REST -> sheetControl(event, "rest", "long:");
            case CharacterArt.ID -> characterArt.openForm(event);
            default -> {
                return false;
            }
        }
        return true;
    }

    /**
     * Draws one section of the sheet.
     *
     * @param panelUuid the character of the panel that holds the select, or null for a command
     */
    private boolean runSection(BotInteraction event, String value, String panelUuid) {
        if (SWITCH.equals(value)) {
            Optional<GuildConfig> guildOpt = guildCtx.resolve(event);
            if (guildOpt.isEmpty()) return true;
            event.deferReply(true).queue();
            showActorPicker(guildOpt.get(), event, "Choose the character to make active.");
            return true;
        }
        if (OVERVIEW.equals(value)) {
            event.deferReply(true).queue();
            hubs.refresh(event, MenuHub.SHEET);
            return true;
        }
        Optional<SheetSection> section = SheetSection.byValue(value);
        if (section.isEmpty()) return false;
        Optional<GuildConfig> guild = guildCtx.resolve(event);
        if (guild.isEmpty()) return true;
        event.deferReply(true).queue();
        sections.show(section.get(), guild.get(), GuildContextService.discordUserId(event), panelUuid,
            event.getHook());
        return true;
    }

    /**
     * Runs an initiative roll, a death save or a rest on the active character.
     *
     * <p>A button of the panel carries the character uuid. A command carries none, thus the
     * bot reads the active character of the user. That is the character whose sheet the panel
     * draws, so the two paths act on the same one.
     */
    private void sheetControl(BotInteraction event, String action, String prefix) {
        Optional<GuildConfig> guildOpt = guildCtx.resolve(event);
        if (guildOpt.isEmpty()) return;
        // Reading the active character can cost a relay call, and Discord gives a command 3
        // seconds to answer. The bot therefore acknowledges first. The wrapper holds that
        // acknowledgement, thus the shared body below cannot answer the command a second
        // time, which Discord refuses. A command fixes the privacy of its answer when it
        // defers, thus a roll defers with the flag of RollPost and a rest defers privately.
        GuildConfig guild = guildOpt.get();
        boolean privately = "rest".equals(action) || RollPost.privateReply(guild, botService.getJda());
        BotInteraction as = SyntheticInteraction.from(event).ephemeral()
            .acknowledgeWith(() -> event.deferReply(privately).queue()).build();
        as.deferReply(true).queue();
        String uuid;
        try {
            uuid = activeActorUuid(guild, event);
        } catch (RelayException e) {
            log.infof("Could not resolve the character of Discord user %s: %s",
                GuildContextService.discordUserId(event), e.getMessage());
            as.getHook().sendEphemeral(EmbedFactory.error("Foundry is not reachable",
                Texts.FOUNDRY_UNREACHABLE));
            return;
        }
        if (uuid == null) {
            as.getHook().sendEphemeral(actorLookup.noCharacter(guild, GuildContextService.discordUserId(event)));
            return;
        }
        characterSheet.run(as, action, prefix + uuid);
    }

    /**
     * Opens the hit point modal.
     *
     * <p>A button of the panel carries the character uuid, and the modal id keeps it. A panel
     * stays on the screen after the user makes a different character active, and its buttons
     * must change the character that it shows. A command carries no uuid, thus its modal id
     * holds {@value #ACTIVE} and {@link #handleModal} reads the active character.
     *
     * @param panelUuid the character of the panel, or null for a command
     */
    private void hpModal(BotInteraction event, String actionId, String panelUuid) {
        String field = switch (actionId) {
            case HEAL -> "Heal amount";
            case DAMAGE -> "Damage amount";
            default -> "Temporary HP";
        };
        String id = actionId + ":" + (panelUuid == null || panelUuid.isBlank() ? ACTIVE : panelUuid);
        LocalModals.askOrButton(event, field, Modal.create(LocalModals.id(id, event), field)
                .addComponents(Modals.field(HitPointChange.FIELD, field, TextInputStyle.SHORT, true, 6))
                .build(), id);
    }

    /**
     * Opens the Send currency form of the menu engine.
     *
     * <p>The click comes from the Inventory section, thus the form takes the place of that
     * section.
     */
    private void giveCurrency(BotInteraction event) {
        Optional<GuildConfig> guild = guildCtx.resolve(event);
        if (guild.isEmpty()) return;
        hubs.openCapability(event, guild.get(), hubs.context(event, guild.get()), GIVE_CURRENCY_CAPABILITY);
    }

    /**
     * The character that the user acts as, from the stored choice or from the world.
     *
     * @return the actor uuid, or null when the Foundry user has no character
     * @throws RelayException when the bot could not read the world
     */
    private String activeActorUuid(GuildConfig guild, BotInteraction event) {
        return activeActors.uuid(guild, GuildContextService.discordUserId(event));
    }

    /**
     * Makes one character active and draws its sheet.
     *
     * <p>The panel arrives as a new private message. The picker that the user clicked was
     * built with embeds, and Discord does not accept an embed and a component tree in one
     * message.
     */
    @Transactional
    void handleActorSelect(BotSelectInteraction event) {
        Optional<GuildConfig> guildOpt = guildCtx.resolve(asInteraction(event));
        if (guildOpt.isEmpty()) return;
        GuildConfig guild = guildOpt.get();
        event.deferEdit();

        String uuid = event.getValues().isEmpty() ? null : event.getValues().get(0);
        if (uuid == null) return;
        String discordUserId = event.getMember().getId();
        if (!actorLookup.owns(guild, discordUserId, uuid)) {
            event.getHook().sendEphemeral(EmbedFactory.error("Not your character",
                    "Your Foundry user does not own this character."));
            return;
        }
        activeActors.choose(guild, discordUserId, uuid);
        hubs.open(SyntheticInteraction.from(event).ephemeral().build(), MenuHub.SHEET);
    }

    /** True for a button that {@link #handleButton} answers. */
    public static boolean ownsButton(String id) {
        return id.startsWith("sheet:hp") || CharacterArt.ID.equals(id) || GIVE_CURRENCY.equals(id);
    }

    public void handleButton(BotButtonInteraction event) {
        String id = event.getComponentId();
        BotInteraction as = SyntheticInteraction.from(event).ephemeral()
            .acknowledgeWith(event::deferEdit).modalsWith(event::openModal).build();
        if (GIVE_CURRENCY.equals(id)) {
            giveCurrency(as);
        } else if (CharacterArt.ID.equals(id)) {
            characterArt.openForm(as);
        } else {
            String control = prefix(id);
            if (HEAL.equals(control) || DAMAGE.equals(control) || TEMP_HP.equals(control)) {
                hpModal(as, control, id.substring(control.length() + 1));
            }
        }
    }

    public void handleModal(BotModalInteraction event) {
        String id = event.getModalId();
        if (CharacterArt.ID.equals(LocalModals.actionId(id))) {
            characterArt.handleModal(event, this::activeActorUuid);
            return;
        }
        String plainId = LocalModals.actionId(id);
        String control = prefix(plainId);
        if (!HEAL.equals(control) && !DAMAGE.equals(control) && !TEMP_HP.equals(control)) return;
        String panelUuid = plainId.substring(control.length() + 1);
        LocalModals.acknowledge(event);
        BotInteraction as = SyntheticInteraction.from(event).ephemeral().build();
        Integer amount = HitPointChange.wholeNumber(event.getValue(HitPointChange.FIELD));
        if (amount == null) {
            as.getHook().sendMessageEmbeds(EmbedFactory.error(hpLabel(control), HitPointChange.NOT_WHOLE)).queue();
            return;
        }
        // Each of the three forms names its direction. A sign would turn Heal into Damage,
        // and the world has no temporary hit points below 0.
        if (amount < 0) {
            as.getHook().sendMessageEmbeds(EmbedFactory.error(hpLabel(control), HitPointChange.NOT_NEGATIVE)).queue();
            return;
        }
        Optional<GuildConfig> guildOpt = guildCtx.resolve(as);
        if (guildOpt.isEmpty()) return;
        GuildConfig guild = guildOpt.get();
        String foundryUserId = links.require(guild, as).orElse(null);
        if (foundryUserId == null) return;
        String discordUserId = GuildContextService.discordUserId(as);
        // The uuid of a panel comes back from the client. The read and the write carry the
        // user id, and the Foundry module makes the owner check.
        boolean active = ACTIVE.equals(panelUuid) || panelUuid.isBlank();
        JsonNode actor;
        try {
            actor = active ? actorLookup.getActorDetails(guild, discordUserId)
                : actorLookup.getActorDetails(guild, discordUserId, panelUuid);
        } catch (RelayException e) {
            if (active || !ActorLookupService.isMissingActor(e)) throw e;
            as.getHook().sendMessageEmbeds(EmbedFactory.error(hpLabel(control), Texts.PANEL_CHARACTER_GONE)).queue();
            return;
        }
        JsonNode stats = actor == null ? null : actor.path("data").path("stats");
        String uuid = stats == null ? null : active ? EmbedFactory.text(stats, "uuid", null) : panelUuid;
        if (uuid == null) {
            as.getHook().sendMessageEmbeds(actorLookup.noCharacter(guild, discordUserId)).queue();
            return;
        }
        MessageEmbed card = TEMP_HP.equals(control)
            ? setTempHp(guild, uuid, stats, amount, foundryUserId)
            : changeHp(guild, uuid, stats, HEAL.equals(control) ? amount : -amount, foundryUserId);
        as.getHook().sendMessageEmbeds(card).queue();
    }

    /** Heals the character by a positive change or damages it by a negative one. */
    private MessageEmbed changeHp(GuildConfig guild, String uuid, JsonNode stats, int change, String foundryUserId) {
        HitPointChange.apply(coreClient, guild, uuid, change, foundryUserId);
        int max = EmbedFactory.asInt(stats.path("hp"), "max", 0);
        int cur = hpAfter(EmbedFactory.asInt(stats.path("hp"), "value", 0), change, max);
        String name = EmbedFactory.text(stats, "name", "Character");
        boolean heal = change >= 0;
        EmbedBuilder eb = EmbedFactory.base(heal ? name + " healed " + change + " HP" : name + " took " + -change + " damage",
            cur == 0 ? EmbedFactory.COLOR_DANGER : (heal ? EmbedFactory.COLOR_SUCCESS : EmbedFactory.COLOR_WARN));
        EmbedFactory.setPortrait(eb, stats);
        eb.setDescription(EmbedFactory.hpBar(cur, max));
        return eb.build();
    }

    /** The hit points after a change, held between 0 and the maximum, as the dnd5e system holds them. */
    static int hpAfter(int value, int change, int max) {
        int next = Math.max(0, value + change);
        return max > 0 ? Math.min(max, next) : next;
    }

    private MessageEmbed setTempHp(GuildConfig guild, String uuid, JsonNode stats, int amount, String foundryUserId) {
        coreClient.updateEntity(guild, uuid, Map.of("system.attributes.hp.temp", amount), foundryUserId);
        return EmbedFactory.success(EmbedFactory.text(stats, "name", "Character"),
            "Temporary HP is now **" + amount + "**.");
    }

    // ------------------------------------------------------------------ view

    /**
     * The sheet, as one Components V2 container.
     *
     * <p>{@link CharacterSheetBuilder#embed} stays the single source of the sheet text, so
     * the panel and the live sheet message of the actor channel read the same. This method
     * only moves the title, the body and the fields of that embed into text displays.
     */
    private Navigator.LandingSource.Lead sheetBlock(JsonNode actorData) {
        MessageEmbed sheet = CharacterSheetBuilder.embed(actorData);
        String uuid = EmbedFactory.text(actorData.path("stats"), "uuid", "");
        String heading = "### " + (sheet.getTitle() == null ? "Character" : sheet.getTitle());
        String body = sheet.getDescription() == null ? "" : sheet.getDescription();
        String portrait = sheet.getThumbnail() == null ? null : sheet.getThumbnail().getUrl();

        List<ContainerChildComponent> children = new ArrayList<>();
        if (portrait != null) {
            children.add(body.isBlank()
                ? Section.of(Thumbnail.fromUrl(portrait), TextDisplay.of(heading))
                : Section.of(Thumbnail.fromUrl(portrait), TextDisplay.of(heading), TextDisplay.of(body)));
        } else {
            children.add(TextDisplay.of(heading));
            if (!body.isBlank()) children.add(TextDisplay.of(body));
        }
        for (MessageEmbed.Field field : sheet.getFields()) {
            if (field.getName() == null || field.getValue() == null) continue;
            children.add(TextDisplay.of("**" + field.getName() + "**\n" + field.getValue()));
        }
        children.add(Separator.createDivider(Separator.Spacing.SMALL));
        children.add(ActionRow.of(sectionSelect(uuid)));
        children.addAll(CharacterSheetBuilder.actionRows(uuid));
        children.add(ActionRow.of(
            Button.success(HEAL + ":" + uuid, hpLabel(HEAL)),
            Button.danger(DAMAGE + ":" + uuid, hpLabel(DAMAGE)),
            Button.secondary(TEMP_HP + ":" + uuid, hpLabel(TEMP_HP)),
            Button.secondary(CharacterArt.ID, CharacterArt.ACTION.label())));
        return new Navigator.LandingSource.Lead(children, sheet.getColor());
    }

    /**
     * Shows the character picker as a private follow-up message.
     *
     * <p>The user reaches this from "Switch character", which has nothing to offer when the
     * user owns one character only.
     */
    private void showActorPicker(GuildConfig guild, BotInteraction event, String prompt) {
        String discordUserId = event.getUser().getId();
        List<SelectOption> options = ownedOptions(guild, discordUserId);
        if (options.isEmpty()) {
            event.getHook().sendEphemeral(EmbedFactory.error("No characters",
                "Your Foundry user owns no characters. Ask the GM to give you the ownership of one."));
            return;
        }
        if (options.size() == 1) {
            event.getHook().sendEphemeral(
                EmbedFactory.base("Switch character", EmbedFactory.COLOR_NORMAL)
                    .setDescription("You own one character.").build());
            return;
        }
        event.getHook().sendMessageEmbeds(
                EmbedFactory.base("Switch character", EmbedFactory.COLOR_NORMAL)
                    .setDescription(prompt).build())
            .addComponents(ActionRow.of(StringSelectMenu.create("sheet:actor")
                .setPlaceholder("Choose a character…").addOptions(options).build()))
            .setEphemeral(true)
            .queue();
    }

    /** The picker, drawn inside the panel when the panel has no character to show. */
    private List<ContainerChildComponent> pickerBlock(List<SelectOption> options, String prompt) {
        List<ContainerChildComponent> children = new ArrayList<>();
        children.add(TextDisplay.of("### Character sheet"));
        if (options.isEmpty()) {
            children.add(TextDisplay.of("Your Foundry user owns no characters. Ask the GM to give "
                + "you the ownership of one."));
        } else {
            children.add(TextDisplay.of(prompt));
            children.add(ActionRow.of(StringSelectMenu.create("sheet:actor")
                .setPlaceholder("Choose a character…").addOptions(options).build()));
        }
        return children;
    }

    /** The characters that the Foundry user of this Discord user owns, at most 25. */
    List<SelectOption> ownedOptions(GuildConfig guild, String discordUserId) {
        ActiveActorService.Roster roster = activeActors.roster(guild, discordUserId);
        List<SelectOption> options = new ArrayList<>();
        for (JsonNode actor : ActiveActorService.preferPlayerCharacters(roster.owned())) {
            String uuid = actor.path("uuid").asText("");
            if (uuid.isBlank()) continue;
            String name = actor.path("name").asText("");
            options.add(SelectOption.of(EmbedFactory.cut(name.isBlank() ? "Unknown" : name, 100), uuid)
                .withDefault(uuid.equals(roster.active())));
            if (options.size() >= Modals.MAX_OPTIONS) break;
        }
        return options;
    }

    /**
     * The section select.
     *
     * <p>The option value stays the short name, because the component id already names the
     * hub. {@link #handleSectionSelect} adds the {@link #SECTION} prefix, thus the select and
     * the search reach the same body.
     */
    private StringSelectMenu sectionSelect(String uuid) {
        List<SelectOption> opts = new ArrayList<>();
        opts.add(SelectOption.of("Overview", OVERVIEW));
        for (SheetSection s : SheetSection.values()) opts.add(SelectOption.of(s.label, s.value));
        opts.add(SelectOption.of("Switch character…", SWITCH));
        return StringSelectMenu.create("sheet:sec:" + uuid)
            .setPlaceholder("View a section…").addOptions(opts).build();
    }

    private JsonNode loadActorData(GuildConfig guild, String discordUserId) {
        JsonNode resp = actorLookup.getActorDetails(guild, discordUserId);
        if (resp == null) return null;
        JsonNode data = resp.path("data");
        return data.isMissingNode() ? null : data;
    }

    private String prefix(String customId) {
        int last = customId.lastIndexOf(':');
        return last < 0 ? customId : customId.substring(0, last);
    }

    /**
     * The select, as an interaction that can answer for itself.
     *
     * <p>The acknowledgement matters. {@code GuildContextService.resolve} answers a server
     * with no world by replying, and a copy with no hook of its own cannot acknowledge the
     * select. Discord then shows "This interaction failed".
     */
    private BotInteraction asInteraction(BotSelectInteraction sel) {
        return SyntheticInteraction.from(sel)
            .acknowledgeWith(sel::deferEdit).ephemeral().build();
    }
}
