package io.github.threehats.portal.commands;

import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.interaction.BotButtonInteraction;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.SyntheticInteraction;
import io.github.threehats.portal.menu.LocalAction;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.menu.Navigator;
import io.github.threehats.portal.persistence.GuildConfig;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.container.ContainerChildComponent;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.components.textdisplay.TextDisplay;

import java.util.ArrayList;
import java.util.List;

/**
 * The {@code /party} hub.
 *
 * <p>The panel is the roster. It shows the player character of every Foundry user of the
 * world, online or offline, with the name, the hit point meter and the conditions of each
 * one. The engine draws the block again on every draw of the landing screen, so Refresh and
 * a Back control from a deeper screen both bring back live readings.
 *
 * <p>One view shows the name, the hit points and the conditions together. The class keeps
 * the {@code party:refresh} component id. {@link PartyCommands} builds the roster.
 *
 * <p>{@link #ACTIONS} declares Refresh and the member select for the search, so {@code /do}
 * and {@code /party action:} reach them as well as the panel does.
 *
 * <p>A GM in a dnd5e world also gets the Grant currency button and the member select.
 * {@link CurrencyGrant} owns the button and declares it for the search. The select opens the
 * card of one character, which {@link PartyMemberCard} owns.
 */
@ApplicationScoped
public class PartyHub implements HubNavigation.HubLanding, HubNavigation.HubLocal {

    static final String REFRESH = "party:refresh";

    public static final List<LocalAction> ACTIONS = List.of(
        new LocalAction(REFRESH, MenuHub.PARTY, "Roster", "Refresh", AccessLevel.PLAYER,
            "Reads the world again and draws the party roster."),
        new LocalAction(PartyMemberCard.PREFIX, MenuHub.PARTY, "Roster", "Member", AccessLevel.GM,
            "Opens one member of the party: Damage / Heal, Award experience, Apply a condition, "
                + "Remove a condition or an effect.", "dnd5e", null));

    @Inject HubNavigation hubs;
    @Inject PartyCommands party;
    @Inject PartyMemberCard memberCard;

    /** Opens the party panel as a private message. */
    public void showPanel(BotInteraction event) {
        hubs.open(event, MenuHub.PARTY);
    }

    @Override
    public MenuHub hub() {
        return MenuHub.PARTY;
    }

    @Override
    public Navigator.LandingSource.Lead block(GuildConfig guild, MenuContext ctx) {
        List<PartyCommands.Row> rows = party.roster(guild);
        boolean gm = ctx.gm() && ctx.supports("dnd5e");
        List<ContainerChildComponent> children = new ArrayList<>();
        children.add(TextDisplay.of("### Party"));
        children.add(TextDisplay.of(PartyCommands.text(rows)));
        StringSelectMenu members = gm ? PartyMemberCard.memberSelect(rows) : null;
        if (members != null) children.add(ActionRow.of(members));
        children.add(gm
            ? ActionRow.of(Button.secondary(REFRESH, "Refresh"),
                Button.secondary(CurrencyGrant.GRANT, "Grant currency"))
            : ActionRow.of(Button.secondary(REFRESH, "Refresh")));
        return new Navigator.LandingSource.Lead(children, EmbedFactory.COLOR_NORMAL);
    }

    /** Reads the world again and rewrites the panel in place. */
    public void handleButton(BotButtonInteraction event) {
        runLocal(SyntheticInteraction.from(event)
            .acknowledgeWith(event::deferEdit).build(), event.getComponentId());
    }

    @Override
    public List<LocalAction> localActions() {
        return ACTIONS;
    }

    @Override
    public boolean runLocal(BotInteraction event, String actionId) {
        if (PartyMemberCard.PREFIX.equals(actionId)) {
            memberCard.ask(event);
            return true;
        }
        if (!REFRESH.equals(actionId)) {
            return false;
        }
        event.deferReply(true).queue();
        hubs.refresh(event, MenuHub.PARTY);
        return true;
    }
}
