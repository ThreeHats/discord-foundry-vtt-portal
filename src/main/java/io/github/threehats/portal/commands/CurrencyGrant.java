package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.format.RelayText;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.BotButtonInteraction;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.BotModalInteraction;
import io.github.threehats.portal.interaction.BotSelectInteraction;
import io.github.threehats.portal.interaction.ComponentView;
import io.github.threehats.portal.interaction.SyntheticInteraction;
import io.github.threehats.portal.menu.LocalAction;
import io.github.threehats.portal.menu.LocalModals;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.menu.Picker;
import io.github.threehats.portal.menu.feed.RelayJson;
import io.github.threehats.portal.menu.feed.RelayPickerFeeds;
import io.github.threehats.portal.menu.feed.RelayQuery;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.container.Container;
import net.dv8tion.jda.api.components.container.ContainerChildComponent;
import net.dv8tion.jda.api.components.selections.SelectMenu;
import net.dv8tion.jda.api.components.selections.SelectOption;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.components.textdisplay.TextDisplay;
import net.dv8tion.jda.api.components.textinput.TextInputStyle;
import net.dv8tion.jda.api.modals.Modal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Grant currency, the GM control of {@code /party} that gives coins to one or more actors.
 *
 * <p>The relay has no call that adds coins to many actors at once. {@code modify-currency}
 * takes one actor, one denomination and one amount, thus the grant sends one call for each
 * actor and each denomination with a value. The report gives one line for each actor.
 *
 * <p>The form has two steps, because a modal holds five components and the grant needs six.
 * The modal takes the five amounts. The next message holds a multi select of the actors, and
 * its id carries the amounts, so no state waits between the steps.
 *
 * <ul>
 *   <li>{@code party:grant}: the control, and the modal of the amounts</li>
 *   <li>{@code party:grantto:{amounts}}: the actor select, for example
 *       {@code party:grantto:gp=10,sp=5}</li>
 * </ul>
 */
@ApplicationScoped
public class CurrencyGrant implements HubNavigation.HubLocal {

    /** The first part of every id that this class owns. */
    public static final String PREFIX = "party:grant";

    /** The control, the button and the modal of the amounts. */
    static final String GRANT = PREFIX;
    static final String PICK = "party:grantto:";

    /** The denominations of dnd5e, in the order of the form, with the label of each one. */
    static final Map<String, String> DENOMINATIONS = denominations();

    /** The largest amount that one field takes. Six digits keep the select id short. */
    static final long MAX_AMOUNT = 999_999;

    public static final List<LocalAction> ACTIONS = List.of(
        new LocalAction(GRANT, MenuHub.PARTY, "Rewards", "Grant currency", AccessLevel.GM,
            "Gives the same coins to one or more actors.", "dnd5e", "dnd5e:write"));

    @Inject GuildContextService guildCtx;
    @Inject LinkLookup links;
    @Inject FoundryRelayClient relay;

    /**
     * How long the bot remembers the message of a grant. The first pick removes the select
     * with an edit, and that edit arrives in seconds. The time is the life of the hook of the
     * message, which is much longer.
     */
    static final long GRANT_MEMORY_MS = 15 * 60 * 1000L;

    // The messages whose select started a grant, with the time of the pick. Picks run on
    // more than one thread and the edit that removes the select is async, thus a second fast
    // pick stops here.
    final Map<String, Long> granted = new ConcurrentHashMap<>();

    /** The time in milliseconds. A test sets it. */
    LongSupplier clock = System::currentTimeMillis;

    /** True for the first pick on a message. Each call drops the entries that are too old to matter. */
    private boolean firstPick(String messageId) {
        long now = clock.getAsLong();
        granted.values().removeIf(at -> now - at > GRANT_MEMORY_MS);
        return granted.putIfAbsent(messageId, now) == null;
    }

    private static Map<String, String> denominations() {
        Map<String, String> out = new LinkedHashMap<>();
        out.put("pp", "Platinum (pp)");
        out.put("gp", "Gold (gp)");
        out.put("ep", "Electrum (ep)");
        out.put("sp", "Silver (sp)");
        out.put("cp", "Copper (cp)");
        return Collections.unmodifiableMap(out);
    }

    // ----------------------------------------------------------- declaration

    @Override
    public MenuHub hub() {
        return MenuHub.PARTY;
    }

    @Override
    public List<LocalAction> localActions() {
        return ACTIONS;
    }

    /** Opens the form of the amounts. */
    @Override
    public boolean runLocal(BotInteraction event, String actionId) {
        if (!GRANT.equals(actionId)) {
            return false;
        }
        // The panel draws the button for a GM alone. That is not the boundary: a button id
        // comes back from the client, and a user can replay one.
        if (!guildCtx.requireFoundryGm(event, "Grant currency")) {
            return true;
        }
        Modal.Builder modal = Modal.create(LocalModals.id(GRANT, event), "Grant currency");
        DENOMINATIONS.forEach((key, label) ->
            modal.addComponents(Modals.field(key, label, TextInputStyle.SHORT, false, 6)));
        LocalModals.askOrButton(event, "Grant currency", modal.build(), GRANT);
        return true;
    }

    /** Answers the Grant currency button of the party panel. */
    public void handleButton(BotButtonInteraction event) {
        runLocal(SyntheticInteraction.from(event).ephemeral()
            .acknowledgeWith(event::deferEdit).modalsWith(event::openModal).build(), GRANT);
    }

    // ---------------------------------------------------------------- amounts

    /** Reads the amounts and asks which actors get them. */
    public void handleModal(BotModalInteraction event) {
        if (!GRANT.equals(LocalModals.actionId(event.getModalId()))) {
            return;
        }
        BotInteraction as = SyntheticInteraction.from(event).ephemeral().build();
        Optional<GuildConfig> guildOpt = guildCtx.resolve(as);
        LocalModals.acknowledge(event);
        if (guildOpt.isEmpty() || !guildCtx.requireFoundryGm(as)) {
            return;
        }
        GuildConfig guild = guildOpt.get();

        Map<String, String> typed = new HashMap<>();
        DENOMINATIONS.keySet().forEach(key -> typed.put(key, event.getValue(key)));
        Amounts amounts = Amounts.parse(typed);
        if (amounts.error() != null) {
            as.getHook().sendEphemeral(EmbedFactory.error("Grant currency", amounts.error()));
            return;
        }

        // A call with no user id has the authority of the key, thus an empty link stops here.
        Optional<String> gmUser = links.require(guild, as);
        if (gmUser.isEmpty()) {
            return;
        }
        ActorChoices choices;
        try {
            choices = actorChoices(relay.get(guild, "/actors/summary", actorQuery(gmUser.get())));
        } catch (RuntimeException e) {
            as.getHook().sendEphemeral(EmbedFactory.error("Grant currency",
                RelayText.reasonOr(e, "The bot could not read the actors of the world.")));
            return;
        }
        if (choices.options().isEmpty()) {
            as.getHook().sendEphemeral(EmbedFactory.error("Grant currency", "The world has no actor."));
            return;
        }
        as.getHook().sendComponents(ComponentView.of(Container.of(List.<ContainerChildComponent>of(
            TextDisplay.of(prompt(amounts, choices)),
            ActionRow.of(StringSelectMenu.create(PICK + amounts.encode())
                .setPlaceholder("Choose the actors…")
                .setMinValues(1).setMaxValues(choices.options().size())
                .addOptions(choices.options()).build())))
            .withAccentColor(EmbedFactory.COLOR_NORMAL))).setEphemeral(true).queue();
    }

    /** The actors that the select offers, and the number of actors in the world. */
    record ActorChoices(List<SelectOption> options, int total) {
        boolean cut() {
            return total > options.size();
        }
    }

    /** The text above the select. It tells the GM when the list does not show every actor. */
    static String prompt(Amounts amounts, ActorChoices choices) {
        String text = "### Grant currency\nGive " + amounts.describe() + " to each actor that you choose.";
        if (choices.cut()) {
            text += "\nThe list shows " + choices.options().size() + " of " + choices.total()
                + " actors. Characters come first.";
        }
        return text;
    }

    /** The actor list read, with the largest limit, so that the report can name each actor. */
    private static Map<String, String> actorQuery(String foundryUserId) {
        Map<String, String> query = RelayQuery.forUser(foundryUserId);
        query.put("limit", String.valueOf(RelayPickerFeeds.ACTOR_LIMIT));
        return query;
    }

    /**
     * The actors that the select offers.
     *
     * <p>A select holds 25 options. The player characters come first, because a grant is
     * mostly for the party, and the list stops at the limit.
     */
    static ActorChoices actorChoices(JsonNode answer) {
        List<SelectOption> characters = new ArrayList<>();
        List<SelectOption> others = new ArrayList<>();
        for (JsonNode row : RelayJson.collection(answer, "actors")) {
            String uuid = RelayJson.text(row, "uuid");
            String name = RelayJson.text(row, "name");
            if (uuid == null || name == null) continue;
            String type = RelayJson.text(row, "type");
            SelectOption option = SelectOption.of(Picker.trim(name), uuid);
            option = type == null ? option : option.withDescription(type);
            ("character".equals(type) ? characters : others).add(option);
        }
        List<SelectOption> out = new ArrayList<>(characters);
        out.addAll(others);
        List<SelectOption> shown = out.size() > SelectMenu.OPTIONS_MAX_AMOUNT
            ? out.subList(0, SelectMenu.OPTIONS_MAX_AMOUNT) : out;
        return new ActorChoices(List.copyOf(shown), out.size());
    }

    // ------------------------------------------------------------------ grant

    /**
     * Removes the select, sends the calls for the chosen actors, and then writes the report in
     * place of the select.
     */
    public void handleSelect(BotSelectInteraction event) {
        String id = event.getComponentId();
        if (!id.startsWith(PICK)) {
            return;
        }
        BotInteraction as = SyntheticInteraction.from(event).ephemeral().build();
        Optional<GuildConfig> guildOpt = guildCtx.resolve(as);
        event.deferEdit();
        if (guildOpt.isEmpty() || !guildCtx.requireFoundryGm(as)) {
            return;
        }
        GuildConfig guild = guildOpt.get();
        Amounts amounts = Amounts.decode(id.substring(PICK.length()));
        if (amounts.error() != null) {
            event.getHook().sendEphemeral(EmbedFactory.error("Grant currency", amounts.error()));
            return;
        }
        String foundryUserId = links.require(guild, as).orElse(null);
        if (foundryUserId == null) {
            return;
        }
        if (!firstPick(event.getMessageId())) {
            return;
        }
        // The calls take time. The select goes first, so that the GM sees that the pick is done.
        event.getHook().editComponents(ComponentView.of(Container.of(List.<ContainerChildComponent>of(
            TextDisplay.of("### Grant currency\nGranting…")))
            .withAccentColor(EmbedFactory.COLOR_NORMAL))).queue();

        Map<String, String> names = actorNames(guild, foundryUserId);
        List<Target> targets = new ArrayList<>();
        for (String uuid : event.getValues()) {
            targets.add(new Target(uuid, names.getOrDefault(uuid, uuid)));
        }
        List<Outcome> outcomes = grant(targets, amounts.values(), (uuid, denomination, amount) -> {
            Map<String, Object> body = new HashMap<>();
            body.put("actorUuid", uuid);
            body.put("currency", denomination);
            body.put("amount", amount);
            relay.post(guild, "/dnd5e/modify-currency", body, RelayQuery.forUser(foundryUserId));
        });
        event.getHook().editComponents(ComponentView.of(Container.of(List.<ContainerChildComponent>of(
            TextDisplay.of("### Grant currency\n" + report(outcomes))))
            .withAccentColor(failures(outcomes) == 0 ? EmbedFactory.COLOR_SUCCESS : EmbedFactory.COLOR_WARN)))
            .queue();
    }

    /**
     * The name of each actor, keyed by uuid, for the report.
     *
     * <p>A select answer carries the values alone. A failed read gives an empty map, and the
     * report then names each actor by its uuid.
     */
    private Map<String, String> actorNames(GuildConfig guild, String foundryUserId) {
        Map<String, String> out = new HashMap<>();
        try {
            JsonNode answer = relay.get(guild, "/actors/summary", actorQuery(foundryUserId));
            for (JsonNode row : RelayJson.collection(answer, "actors")) {
                String uuid = RelayJson.text(row, "uuid");
                String name = RelayJson.text(row, "name");
                if (uuid != null && name != null) out.put(uuid, name);
            }
        } catch (RuntimeException e) {
            return Map.of();
        }
        return out;
    }

    // ------------------------------------------------------------------- core

    /** One actor that gets the coins. */
    record Target(String uuid, String name) {}

    /** The answer to one call: an actor, a denomination, and the reason when it failed. */
    record Outcome(Target target, String denomination, long amount, String failure) {
        boolean ok() {
            return failure == null;
        }
    }

    /** One {@code modify-currency} call. A failure throws. */
    @FunctionalInterface
    interface Call {
        void modify(String actorUuid, String denomination, long amount);
    }

    /**
     * Sends one call for each actor and each denomination, in that order.
     *
     * <p>A failed call does not stop the next one. A grant to five actors where one actor is
     * gone still pays the other four, and the report names the one that failed.
     */
    static List<Outcome> grant(List<Target> targets, Map<String, Long> amounts, Call call) {
        List<Outcome> out = new ArrayList<>();
        for (Target target : targets) {
            for (Map.Entry<String, Long> amount : amounts.entrySet()) {
                String failure = null;
                try {
                    call.modify(target.uuid(), amount.getKey(), amount.getValue());
                } catch (RuntimeException e) {
                    failure = RelayText.reasonOr(e, "The world did not accept the change.");
                }
                out.add(new Outcome(target, amount.getKey(), amount.getValue(), failure));
            }
        }
        return out;
    }

    static long failures(List<Outcome> outcomes) {
        return outcomes.stream().filter(o -> !o.ok()).count();
    }

    /**
     * One line for each actor with the coins it got, one line for each failed call, then a
     * total of the actors.
     */
    static String report(List<Outcome> outcomes) {
        Map<Target, List<Outcome>> byActor = new LinkedHashMap<>();
        for (Outcome o : outcomes) {
            byActor.computeIfAbsent(o.target(), t -> new ArrayList<>()).add(o);
        }
        StringBuilder out = new StringBuilder();
        byActor.forEach((target, calls) -> {
            List<String> paid = calls.stream().filter(Outcome::ok)
                .map(o -> o.amount() + " " + o.denomination()).toList();
            if (!paid.isEmpty()) {
                out.append("- ").append(target.name()).append(": ")
                    .append(String.join(", ", paid)).append('\n');
            }
            for (Outcome o : calls) {
                if (o.ok()) continue;
                out.append("- **Failed:** ").append(target.name()).append(": ")
                    .append(o.amount()).append(' ').append(o.denomination())
                    .append(". ").append(o.failure()).append('\n');
            }
        });
        // The total counts actors: the reader chose actors, not one call for each coin.
        int total = byActor.size();
        long failedActors = byActor.values().stream().filter(calls -> calls.stream().anyMatch(o -> !o.ok())).count();
        out.append(failedActors == 0
            ? (total == 1 ? "The actor got the coins." : "All " + total + " actors got the coins.")
            : (total - failedActors) + " of " + total + " actors got all the coins.");
        return out.toString();
    }

    /**
     * The amounts of one grant, keyed by denomination in form order, or the reason that the
     * text gave none.
     */
    record Amounts(Map<String, Long> values, String error) {

        /** Reads the fields of the form. An empty field and a zero are left out. */
        static Amounts parse(Map<String, String> typed) {
            Map<String, Long> values = new LinkedHashMap<>();
            for (Map.Entry<String, String> denomination : DENOMINATIONS.entrySet()) {
                String text = typed.get(denomination.getKey());
                if (text == null || text.isBlank()) continue;
                long amount;
                try {
                    amount = Long.parseLong(text.trim());
                } catch (NumberFormatException e) {
                    return new Amounts(Map.of(), denomination.getValue()
                        + " needs a whole number. " + Texts.gave(text.trim()));
                }
                if (amount < 0 || amount > MAX_AMOUNT) {
                    return new Amounts(Map.of(), denomination.getValue()
                        + " must be from 0 to " + MAX_AMOUNT + ".");
                }
                if (amount > 0) values.put(denomination.getKey(), amount);
            }
            if (values.isEmpty()) {
                return new Amounts(Map.of(), "Give an amount of more than 0 in at least one field.");
            }
            return new Amounts(values, null);
        }

        /** Reads the amounts back from the id of the select. */
        static Amounts decode(String encoded) {
            Map<String, String> typed = new HashMap<>();
            for (String pair : encoded.split(",")) {
                int eq = pair.indexOf('=');
                if (eq > 0) typed.put(pair.substring(0, eq), pair.substring(eq + 1));
            }
            return parse(typed);
        }

        /** The amounts as the select id carries them, for example {@code gp=10,sp=5}. */
        String encode() {
            StringBuilder out = new StringBuilder();
            values.forEach((key, amount) -> {
                if (!out.isEmpty()) out.append(',');
                out.append(key).append('=').append(amount);
            });
            return out.toString();
        }

        /** The amounts as a reader reads them, for example {@code 10 gp and 5 sp}. */
        String describe() {
            List<String> parts = new ArrayList<>();
            values.forEach((key, amount) -> parts.add(amount + " " + key));
            if (parts.size() == 1) return parts.get(0);
            return String.join(", ", parts.subList(0, parts.size() - 1)) + " and " + parts.get(parts.size() - 1);
        }
    }
}
