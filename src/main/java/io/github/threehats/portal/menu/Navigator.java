package io.github.threehats.portal.menu;

import io.github.threehats.portal.capability.FieldKind;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.interaction.BotModalInteraction;
import io.github.threehats.portal.interaction.ComponentView;
import net.dv8tion.jda.api.components.MessageTopLevelComponent;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.container.Container;
import net.dv8tion.jda.api.components.container.ContainerChildComponent;
import net.dv8tion.jda.api.components.separator.Separator;
import net.dv8tion.jda.api.components.textdisplay.TextDisplay;
import net.dv8tion.jda.api.modals.Modal;
import org.jboss.logging.Logger;

import java.awt.Color;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The navigation engine of the hub commands.
 *
 * <p>The navigator renders four screens as Components V2 panels. The landing screen shows
 * the controls of the hub and one way into the other actions. A group screen lists the
 * capabilities. A picker screen fills one entity parameter, with one pick or several. A
 * form screen opens the modals and runs the call. Every screen below the landing screen
 * carries a Back control, and the landing screen carries a Close control.
 *
 * <p>The landing screen is always ONE container with ONE heading. A hub that has controls
 * of its own supplies them through a {@link LandingSource}, and the navigator puts the
 * group select below them, after a separator. A hub with no controls gets the hub title as
 * the heading and the group select under it. The panel never repeats the heading and never
 * shows a page line for a list that fits on one page.
 *
 * <p>The navigator holds no state of its own. It reads a state from {@link MenuStateCache}
 * with the token of the component that the user clicked, and it writes the next state back.
 * A lost token does not dead end a panel, because the token names its own hub. See
 * {@link MenuStateCache#recover}.
 *
 * <p>The class is not a CDI bean. A hub command builds one with the {@link RegistryCatalog}
 * and the landing block of its hub.
 */
public final class Navigator {

    private static final Logger log = Logger.getLogger(Navigator.class);

    /** The number of buttons that Discord holds in one action row. */
    public static final int QUICK_PER_ROW = 5;

    /** The longest line of picks that a picker screen shows. */
    private static final int MAX_CHOSEN_LENGTH = 1000;

    /**
     * The longest text that a form screen shows for one collected value.
     *
     * <p>A modal text input takes 4000 characters, and a message takes 4000 characters of
     * text in total. The state keeps the full value. Only the screen shows a short form.
     */
    private static final int MAX_VALUE_LENGTH = 300;

    /** The longest list of collected values that a form screen shows. */
    private static final int MAX_VALUES_LENGTH = 1800;

    /** The longest list of problems that a form screen shows. A problem can repeat a value. */
    private static final int MAX_PROBLEMS_LENGTH = 700;

    /**
     * The number of quick action rows on a landing screen.
     *
     * <p>Discord holds forty components in a message. A landing screen that goes above that
     * number drops its block first, see {@link #landingView}.
     */
    public static final int MAX_QUICK_ROWS = 2;

    /** What the caller does with a {@link Panel}. */
    public enum Kind {
        /** Show the component view. Edit the panel in place. */
        PANEL,
        /** Open the modal as the direct answer to the click. */
        MODAL,
        /** Run the capability with the state that the panel carries. */
        RUN,
        /** Show the view as a new ephemeral message. The menu lost the state. */
        EXPIRED,
        /** The user closed the panel. Show the view and stop. */
        CLOSED
    }

    /**
     * The answer of the navigator.
     *
     * @param kind  what the caller does next
     * @param view  the panel to show, or null for {@link Kind#MODAL}
     * @param modal the modal to open, or null for every other kind
     * @param state the state behind the panel. The executor reads the collected values from
     *              it on {@link Kind#RUN}
     * @param token the state token of the panel, or null when the panel holds no control
     */
    public record Panel(Kind kind, ComponentView view, Modal modal, MenuState state, String token) {

        /** True when the caller opens a modal. */
        public boolean isModal() {
            return kind == Kind.MODAL;
        }

        /** True when the caller runs the capability. */
        public boolean isRun() {
            return kind == Kind.RUN;
        }

        /** True when the caller sends the view as a new ephemeral message. */
        public boolean isExpired() {
            return kind == Kind.EXPIRED;
        }
    }

    /**
     * The block that one hub draws at the top of its own landing screen.
     *
     * <p>The navigator asks for the block on every draw of a landing screen, thus a live
     * view such as the encounter roster always holds fresh data. The block gives the children
     * of the landing container, not a container of its own, because the landing screen is
     * one container. The block also carries the heading, so the navigator adds none.
     */
    @FunctionalInterface
    public interface LandingSource {

        /** The block of one hub, or {@link Lead#none()} when the hub has no controls. */
        Lead lead(MenuHub hub, MenuContext ctx);

        /**
         * The children and the accent color of one hub block.
         *
         * @param children the components to draw first, the heading included
         * @param accent   the accent color of the landing container, or null for the default
         * @param alone    true when the block is a failure that no action of the hub can work
         *                 through, such as a world that does not answer. The landing then
         *                 draws no quick button and no action select below the block.
         */
        record Lead(List<ContainerChildComponent> children, Color accent, boolean alone) {

            public Lead {
                children = children == null ? List.of() : List.copyOf(children);
            }

            public Lead(List<ContainerChildComponent> children, Color accent) {
                this(children, accent, false);
            }

            /** A failure block, which the landing draws with only the Close control. */
            public static Lead alone(List<ContainerChildComponent> children, Color accent) {
                return new Lead(children, accent, true);
            }

            /** A block with the default accent color. */
            public static Lead of(List<ContainerChildComponent> children) {
                return new Lead(children, null);
            }

            /** A hub that draws no block of its own. */
            public static Lead none() {
                return new Lead(List.of(), null);
            }

            /** True when the hub draws nothing of its own. */
            public boolean isEmpty() {
                return children.isEmpty();
            }
        }
    }

    private final MenuStateCache cache;
    private final RegistryCatalog catalog;
    private final LandingSource landings;
    private final RegistryCatalog.FormLists lists;

    public Navigator(MenuStateCache cache, RegistryCatalog catalog) {
        this(cache, catalog, null);
    }

    /**
     * A navigator that draws the block of a hub on its landing screen.
     *
     * @param landings the source of the hub blocks, or null for a group list on its own
     */
    public Navigator(MenuStateCache cache, RegistryCatalog catalog, LandingSource landings) {
        this(cache, catalog, landings, null);
    }

    private Navigator(MenuStateCache cache, RegistryCatalog catalog, LandingSource landings,
                      RegistryCatalog.FormLists lists) {
        this.cache = cache;
        this.catalog = catalog;
        this.landings = landings;
        this.lists = lists;
    }

    /**
     * A navigator whose forms use lists that the caller already read.
     *
     * <p>A form must be the first answer to a click, and Discord gives that answer three
     * seconds. The caller therefore reads the lists with a time limit, and this navigator
     * reads no form list from the relay.
     *
     * @param lists the lists from {@link RegistryCatalog#formLists}
     */
    public Navigator withLists(RegistryCatalog.FormLists lists) {
        return new Navigator(cache, catalog, landings, lists);
    }

    private FormPlan plan(CapabilityView capability, MenuContext ctx) {
        return catalog.plan(capability, ctx, lists);
    }

    /**
     * The capability whose form a click can open as its first answer, or an empty result.
     *
     * <p>The caller reads this before the acknowledgement, thus the method reads no list from
     * the relay.
     *
     * @param customId the component id that Discord sent
     * @param values   the chosen values of a select, or an empty list for a button
     */
    public Optional<CapabilityView> formOf(String customId, List<String> values, MenuContext ctx) {
        String action = MenuIds.action(customId);
        if (action == null) {
            return Optional.empty();
        }
        String capabilityId = switch (action) {
            case MenuIds.QUICK -> MenuIds.tail(customId);
            case MenuIds.CAPABILITY -> values == null || values.isEmpty() ? null : values.get(0);
            case MenuIds.OPEN, MenuIds.EDIT -> cache
                .resolve(MenuIds.token(customId), ctx.discordUserId(), ctx.guildId())
                .map(MenuState::capabilityId).orElse(null);
            default -> null;
        };
        return capabilityId == null || capabilityId.isBlank()
            ? Optional.empty() : catalog.find(capabilityId, ctx);
    }

    /** Opens a hub at its landing screen. */
    public Panel open(MenuHub hub, MenuContext ctx) {
        return render(MenuState.landing(hub), ctx, null);
    }

    /** Renders one state and stores it, so every control of the panel carries a fresh token. */
    public Panel render(MenuState state, MenuContext ctx) {
        return render(state, ctx, null);
    }

    /**
     * Opens one capability directly, with no hub screen and no group screen.
     *
     * <p>A command that already knows which action the user wants calls this. The answer is
     * the shortest screen that can still collect what the call needs:
     *
     * <ul>
     *   <li>{@link Kind#RUN} when the capability needs no input. The caller runs it.</li>
     *   <li>{@link Kind#MODAL} when a form collects every input. The caller opens the
     *       modal as the direct answer, thus the user types the values and the call runs.
     *       The modal carries {@link MenuIds#COMMAND_FORM_MODAL}, which tells the modal
     *       handler to answer in a new message instead of editing a panel.</li>
     *   <li>{@link Kind#PANEL} when the call needs a picker, more than one form step, or a
     *       confirmation. The panel is the same screen that the menu draws.</li>
     * </ul>
     *
     * @param capabilityId the {@code operationId} to open
     */
    public Panel start(String capabilityId, MenuContext ctx) {
        Optional<CapabilityView> found = catalog.find(capabilityId, ctx);
        if (found.isEmpty()) {
            return notOpen();
        }
        return shortest(found.get(), MenuState.landing(found.get().hub()).toCapability(capabilityId, null),
            ctx, MenuIds.COMMAND_FORM_MODAL);
    }

    /**
     * Opens the picker screen of one parameter of a capability.
     *
     * <p>A hub control calls this when its own select cannot hold the whole list. The Back
     * button of the picker goes to the landing screen of the hub.
     *
     * @param capabilityId the {@code operationId} to open
     * @param parameter    the wire name of the parameter that the picker fills
     */
    public Panel pick(String capabilityId, String parameter, MenuContext ctx) {
        Optional<CapabilityView> found = catalog.find(capabilityId, ctx);
        if (found.isEmpty()) {
            return notOpen();
        }
        return render(MenuState.landing(found.get().hub()).toCapability(capabilityId, null)
            .toPick(parameter, null), ctx, null);
    }

    /**
     * True when the answer to a click can be a modal.
     *
     * <p>The caller reads this before the acknowledgement, thus the method reads no list from
     * the relay. A quick action button and a row of the capability select open a modal only
     * for a capability that {@link RegistryCatalog#mayStartWithModal} accepts. Every other
     * control follows {@link MenuIds#mayOpenModal}.
     *
     * <p>A click on a screen below the landing screen whose state the store lost opens no
     * modal. It gets the landing screen of the hub, and that screen can read the relay.
     *
     * @param customId the component id that Discord sent
     * @param values   the chosen values of a select, or an empty list for a button
     */
    public boolean mayOpenModal(String customId, List<String> values, MenuContext ctx) {
        if (!MenuIds.mayOpenModal(customId)) {
            return false;
        }
        String token = MenuIds.token(customId);
        if (MenuStateCache.stepOf(token) != MenuStep.HUB
                && cache.resolve(token, ctx.discordUserId(), ctx.guildId()).isEmpty()) {
            return false;
        }
        String action = MenuIds.action(customId);
        if (MenuIds.QUICK.equals(action)) {
            return mayStartWithModal(MenuIds.tail(customId), ctx);
        }
        if (MenuIds.CAPABILITY.equals(action)) {
            return mayStartWithModal(values == null || values.isEmpty() ? null : values.get(0), ctx);
        }
        return true;
    }

    /** True when {@link #start} can answer with a modal. The method reads no list from the relay. */
    public boolean mayStartWithModal(String capabilityId, MenuContext ctx) {
        if (capabilityId == null || capabilityId.isBlank()) {
            return false;
        }
        return catalog.find(capabilityId, ctx).map(catalog::mayStartWithModal).orElse(false);
    }

    /**
     * The shortest screen that can still collect what one capability needs.
     *
     * <p>Every way into a capability ends here: the {@code action} option of a slash command,
     * a quick action button of a landing screen, and a row of the capability select. They
     * differ in one value only, the modal id, because Discord takes an edit answer for a
     * modal that a component opened and a new message for a modal that a command opened.
     *
     * @param modalAction {@link MenuIds#COMMAND_FORM_MODAL} or {@link MenuIds#FORM_MODAL}
     */
    private Panel shortest(CapabilityView cap, MenuState state, MenuContext ctx,
                           String modalAction) {
        FormPlan plan = plan(cap, ctx);
        if (cap.access().requiresConfirm()) {
            return render(state, ctx, null);
        }
        if (plan.isEmpty()) {
            return new Panel(Kind.RUN, null, null, state, cache.put(ctx.discordUserId(), ctx.guildId(), state));
        }
        if (firstMissingPick(plan, state) != null) {
            return render(state, ctx, null);
        }
        // An optional list that nothing filled yet keeps the form screen. A modal cannot
        // hold a list of 500 rows, so a jump straight to the modal would hide that input
        // and the user could never reach it.
        if (unfilledPick(plan, state)) {
            return render(state, ctx, null);
        }
        if (FormBuilder.fieldsOf(plan, 0).isEmpty()) {
            return render(state, ctx, null);
        }
        String token = cache.put(ctx.discordUserId(), ctx.guildId(), state);
        try {
            Modal modal = FormBuilder.build(plan, 0, MenuIds.of(modalAction, token), state.params());
            return new Panel(Kind.MODAL, null, modal, state, token);
        } catch (RuntimeException e) {
            // A field that no modal can hold. The panel says what is still needed.
            return render(state, ctx, null);
        }
    }

    /**
     * Answers a button click or a select choice.
     *
     * @param customId the component id that Discord sent
     * @param values   the chosen values of a select, or an empty list for a button
     */
    public Panel handle(String customId, List<String> values, MenuContext ctx) {
        String action = MenuIds.action(customId);
        String token = MenuIds.token(customId);
        if (action == null || token == null) {
            return expired(null);
        }
        if (MenuIds.CLOSE.equals(action)) {
            // Close needs no state, thus it also closes a panel that the store lost.
            return new Panel(Kind.CLOSED, text("Panel closed."), null, null, null);
        }
        MenuStateCache.Recovery recovery = cache.recover(token, ctx.discordUserId(), ctx.guildId());
        if (recovery.expired()) {
            return expired(recovery.hub());
        }
        MenuState state = recovery.state();
        if (recovery.rebuilt()) {
            if (MenuStateCache.stepOf(token) != MenuStep.HUB) {
                return render(state, ctx, expiredNotice(recovery.hub()));
            }
            // The lost state was a landing screen, and the rebuilt state is the same screen.
            // The click continues, because a landing screen can stay open for a full session.
            token = cache.put(ctx.discordUserId(), ctx.guildId(), state);
        }
        String first = values == null || values.isEmpty() ? null : values.get(0);
        return switch (action) {
            case MenuIds.QUICK -> quick(state, MenuIds.tail(customId), token, ctx);
            case MenuIds.TYPE -> {
                // The answer is a modal, thus it comes before the acknowledgement. The label
                // comes from the registry, which reads no list from the relay.
                String label = state.pick() == null ? null : catalog.find(state.capabilityId(), ctx)
                    .map(cap -> catalog.pickerLabel(cap, state.pick())).orElse(null);
                yield label == null ? render(state, ctx, stale())
                    : new Panel(Kind.MODAL, null, Picker.valueModal(token, label,
                        state.param(state.pick())), state, token);
            }
            case MenuIds.GROUP -> first == null ? render(state, ctx, null)
                : render(state.toGroup(groupOf(state, first, ctx), token), ctx, null);
            case MenuIds.CAPABILITY -> first == null ? render(state, ctx, null)
                : capability(state, first, token, ctx);
            case MenuIds.PICK -> first == null ? render(state, ctx, null)
                : pickField(state, ctx) == null ? render(state, ctx, stale())
                : formOrRun(state.withParam(state.pick(), first).toForm(), ctx);
            case MenuIds.PICK_SOME -> pickSome(state, values, ctx);
            case MenuIds.DONE -> pickField(state, ctx) == null ? render(state, ctx, stale())
                : formOrRun(state.toForm(), ctx);
            case MenuIds.CHOOSE -> first == null ? render(state, ctx, null)
                : pickField(state.toPick(first, token), ctx) == null ? render(state, ctx, stale())
                : render(state.toPick(first, token), ctx, null);
            case MenuIds.PREV -> render(state.withPage(state.page() - 1), ctx, null);
            case MenuIds.NEXT -> render(state.withPage(state.page() + 1), ctx, null);
            case MenuIds.CLEAR -> render(state.withSearch(null).withPage(0), ctx, null);
            case MenuIds.SEARCH -> new Panel(Kind.MODAL, null,
                Picker.searchModal(token, "Search", state.search()), state, token);
            case MenuIds.BACK -> back(state, ctx);
            case MenuIds.OPEN -> modal(state, state.formStep(), token, ctx);
            case MenuIds.EDIT -> {
                MenuState reset = state.withFormStep(0);
                yield modal(reset, 0, cache.put(ctx.discordUserId(), ctx.guildId(), reset), ctx);
            }
            case MenuIds.RUN -> run(state, ctx);
            default -> render(state, ctx, null);
        };
    }

    /**
     * Answers a modal submit.
     *
     * <p>The search modal filters the current list. A form modal merges its answers into the
     * state and moves to the next step.
     */
    public Panel submit(BotModalInteraction event, MenuContext ctx) {
        String modalId = event.getModalId();
        String action = MenuIds.action(modalId);
        String token = MenuIds.token(modalId);
        if (action == null || token == null) {
            return expired(null);
        }
        MenuStateCache.Recovery recovery = cache.recover(token, ctx.discordUserId(), ctx.guildId());
        if (recovery.expired()) {
            return expired(recovery.hub());
        }
        MenuState state = recovery.state();
        if (recovery.rebuilt()) {
            return render(state, ctx, expiredNotice(recovery.hub()));
        }
        if (MenuIds.SEARCH_MODAL.equals(action)) {
            return render(state.withSearch(event.getValue(MenuIds.SEARCH_FIELD)).withPage(0), ctx, null);
        }
        if (MenuIds.TYPE_MODAL.equals(action)) {
            String typed = event.getValue(MenuIds.SEARCH_FIELD);
            if (pickField(state, ctx) == null) {
                return render(state, ctx, stale());
            }
            if (typed == null || typed.isBlank()) {
                return render(state, ctx, null);
            }
            return formOrRun(state.withParam(state.pick(), typed.trim()).toForm(), ctx);
        }
        if (!MenuIds.isFormModal(action)) {
            return render(state, ctx, null);
        }
        Optional<CapabilityView> found = catalog.find(state.capabilityId(), ctx);
        if (found.isEmpty()) {
            return render(MenuState.landing(state.hub()), ctx, gone());
        }
        FormPlan plan = plan(found.get(), ctx);
        Map<String, String> answers = FormBuilder.read(plan, state.formStep(), event);
        MenuState next = state.withParams(answers).withFormStep(state.formStep() + 1);
        return formOrRun(next, ctx);
    }

    /**
     * Runs the capability when the last answer completed it, and draws the form when it did
     * not.
     *
     * <p>The picker screen and the form modal both end here. A user who filled the last
     * value therefore gets the answer, and not a screen that repeats the values back and
     * asks for one more click.
     */
    private Panel formOrRun(MenuState state, MenuContext ctx) {
        Optional<CapabilityView> found = catalog.find(state.capabilityId(), ctx);
        if (found.isEmpty()) {
            return render(MenuState.landing(state.hub()), ctx, gone());
        }
        FormPlan plan = plan(found.get(), ctx);
        if (readyToRun(found.get(), plan, state)) {
            return new Panel(Kind.RUN, null, null, state, cache.put(ctx.discordUserId(), ctx.guildId(), state));
        }
        return render(state, ctx, null);
    }

    /**
     * True when the last form answer completed the call.
     *
     * <p>The menu then runs the capability at once. It does not draw the values back and ask
     * for one more click on Run, which is a click that says nothing new.
     *
     * <p>A destructive action never takes this path. It always draws the values and the
     * "Confirm and run" control first, because a delete has no second chance.
     */
    private boolean readyToRun(CapabilityView cap, FormPlan plan, MenuState state) {
        if (cap.access().requiresConfirm()) {
            return false;
        }
        // Not every step, only the steps that hold a required value. Cast a spell carries
        // four optional inputs, thus the plan has one modal step and a pick could never
        // complete the call. The optional inputs stay reachable: the result carries an
        // Options control that opens the same form with every value in it.
        if (state.formStep() < FormBuilder.requiredStepCount(plan)) {
            return false;
        }
        // A user who already fills the modal pages gets every page. Ask the players keeps
        // who sees the answers on its second page, and a call cannot take that back.
        if (state.formStep() > 0 && state.formStep() < FormBuilder.stepCount(plan)) {
            return false;
        }
        // The required lists only. Measure a distance names two tokens, and the overlay makes
        // both required, so a run after the first pick waits for the second. An optional list,
        // such as the target of Cast a spell, stays reachable from the Options control.
        if (unfilledRequiredPick(plan, state)) {
            return false;
        }
        return FormBuilder.validate(plan, state.params()).isEmpty();
    }

    /** The body of the "panel expired" message. The caller sends it as an ephemeral reply. */
    public Panel expired(MenuHub hub) {
        String command = hub == null ? "the command" : "`" + hub.command() + "`";
        return new Panel(Kind.EXPIRED, text("### Panel expired\n"
            + "The bot no longer holds this panel. Open the panel again with " + command + "."),
            null, null, null);
    }

    /** The answer for an action that the bot does not know, or that this user cannot see. */
    private static Panel notOpen() {
        return new Panel(Kind.EXPIRED, text("### Action not available\n"
            + "That action is not open to you."), null, null, null);
    }

    /**
     * Answers the Run control.
     *
     * <p>The method looks the capability up again before it hands the state on. A component
     * id can come back a second time, and the authority of the user can drop between the
     * two clicks. The check is not the only guard. The executor tests the access level
     * again, because a menu that hides a control is not a boundary.
     */
    private Panel run(MenuState state, MenuContext ctx) {
        Optional<CapabilityView> found = catalog.find(state.capabilityId(), ctx);
        if (found.isEmpty()) {
            return render(MenuState.landing(state.hub()), ctx, gone());
        }
        FormPlan plan = plan(found.get(), ctx);
        List<String> problems = FormBuilder.validate(plan, state.params());
        if (!problems.isEmpty()) {
            return render(state, ctx, stillNeeded(problems));
        }
        return new Panel(Kind.RUN, null, null, state, cache.put(ctx.discordUserId(), ctx.guildId(), state));
    }

    /**
     * Answers a quick action button of a landing screen.
     *
     * <p>The button carries its own capability id, so the answer never depends on the
     * position of a button in a list that could have changed. The lookup runs the visibility
     * filter again, thus a button that a user kept on an old panel cannot open an action
     * that the user lost. The path from here is the same one that a menu row takes, and the
     * executor tests the access level a third time before it calls the relay.
     */
    private Panel quick(MenuState state, String capabilityId, String token, MenuContext ctx) {
        if (capabilityId == null || capabilityId.isBlank()) {
            return render(state, ctx, null);
        }
        Optional<CapabilityView> found = catalog.find(capabilityId, ctx);
        if (found.isEmpty()) {
            return render(MenuState.landing(state.hub()), ctx, gone());
        }
        MenuState next = MenuState.landing(state.hub()).toCapability(capabilityId, token);
        return shortest(found.get(), next, ctx, MenuIds.FORM_MODAL);
    }

    /**
     * Answers a row of the capability select of a group screen.
     *
     * <p>The row takes the path of a quick action button: a capability that one modal
     * completes opens that modal at once, and the form screen comes only when the call needs
     * more than one modal.
     */
    private Panel capability(MenuState state, String capabilityId, String token, MenuContext ctx) {
        Optional<CapabilityView> found = catalog.find(capabilityId, ctx);
        if (found.isEmpty()) {
            return render(state, ctx, gone());
        }
        return shortest(found.get(), state.toCapability(capabilityId, token), ctx, MenuIds.FORM_MODAL);
    }

    /**
     * Answers the select of a picker screen that collects more than one pick.
     *
     * <p>The select shows one page. The picks of that page become the chosen rows, and the
     * picks of every other page stay. The screen draws again, with the picks under the list.
     */
    private Panel pickSome(MenuState state, List<String> chosen, MenuContext ctx) {
        ParamField field = pickField(state, ctx);
        if (field == null || field.kind() != FieldKind.PICK_MANY) {
            return render(state, ctx, stale());
        }
        Picker.Page page = Picker.page(catalog.items(field.source(), ctx), state.search(), state.page());
        List<String> onPage = page.items().stream().map(PickerItem::id).toList();
        List<String> picks = new ArrayList<>();
        for (String id : FormBuilder.picked(state.param(field.name()))) {
            if (!onPage.contains(id)) {
                picks.add(id);
            }
        }
        for (String id : chosen == null ? List.<String>of() : chosen) {
            if (onPage.contains(id) && !picks.contains(id)) {
                picks.add(id);
            }
        }
        return render(state.withParam(field.name(), picks.isEmpty() ? null : FormBuilder.array(picks)),
            ctx, null);
    }

    /**
     * The field that a picker screen fills, or null when the state names no picker field of
     * the current plan.
     *
     * <p>A picker or "Type the value" control on an old panel can name a field that the
     * capability does not have now, or come from a screen that fills no field. The caller then
     * draws the screen again with a notice, and does not leave the click with no answer.
     *
     * <p>A field that a modal collects is not a picker field. A component id comes back from
     * the client, and a value for such a field must go through the modal and its checks.
     */
    private ParamField pickField(MenuState state, MenuContext ctx) {
        if (state.pick() == null) {
            return null;
        }
        return catalog.find(state.capabilityId(), ctx)
            .map(cap -> plan(cap, ctx).field(state.pick()))
            .filter(field -> !field.inModal())
            .orElse(null);
    }

    private Panel back(MenuState state, MenuContext ctx) {
        if (!state.hasBack()) {
            return render(MenuState.landing(state.hub()), ctx, null);
        }
        MenuStateCache.Recovery parent = cache.recover(state.backToken(), ctx.discordUserId(), ctx.guildId());
        if (parent.expired()) {
            return render(MenuState.landing(state.hub()), ctx, null);
        }
        // A lost landing screen is the same screen when it is rebuilt, thus it needs no notice.
        boolean lostBelowLanding = parent.rebuilt()
            && MenuStateCache.stepOf(state.backToken()) != MenuStep.HUB;
        return render(parent.state(), ctx, lostBelowLanding ? expiredNotice(parent.hub()) : null);
    }

    /**
     * Renders one state with a line of text above it.
     *
     * @param notice the text, or null for none
     */
    public Panel render(MenuState state, MenuContext ctx, String notice) {
        return switch (state.step()) {
            case HUB -> renderHub(state, ctx, notice);
            case CAPABILITY -> renderCapabilities(state, ctx, notice);
            case PICK -> renderPick(state, ctx, notice);
            case FORM -> renderForm(state, ctx, notice);
        };
    }

    /**
     * The landing screen of one hub, as ONE container with ONE heading.
     *
     * <p>The order is: the block of the hub, a separator, and the way into the other
     * actions. A hub with no block gets the hub title as the heading instead. The panel
     * carries no second heading and no page line, because the group list of every hub fits
     * on one page today.
     *
     * <p>A block that carries the panel above a Discord limit drops out. The user keeps the
     * actions, which is the part that no other screen offers.
     */
    private Panel renderHub(MenuState state, MenuContext ctx, String notice) {
        LandingSource.Lead lead = lead(state.hub(), ctx);
        // A failure block stands alone: each action below it would fail in the same way.
        List<String> groups = lead.alone() ? List.of() : catalog.groups(state.hub(), ctx);
        List<PickerItem> items = new ArrayList<>(groups.size());
        for (String group : groups) {
            items.add(PickerItem.of(clamp(group), group));
        }
        Picker.Page page = Picker.page(items, state.search(), state.page());
        state = onPage(state, page);
        String token = cache.put(ctx.discordUserId(), ctx.guildId(), state);
        List<ActionRow> quick = lead.alone() ? List.of() : quickRows(state.hub(), ctx, token);

        // The block of a hub carries the heading. A hub with no block gets the hub title,
        // and it always sits above the quick buttons.
        String heading = lead.isEmpty() ? "### " + state.hub().title() : null;

        List<ContainerChildComponent> tail = new ArrayList<>();
        if (items.isEmpty()) {
            // A select with no option is a control that cannot work, thus the panel shows
            // none. A hub with a block needs no line in its place: the block is the panel.
            if (lead.isEmpty()) {
                tail.add(TextDisplay.of("No other action of this panel is open to you right now."));
            }
        } else {
            if (page.pageCount() > 1 || page.searching()) {
                tail.add(TextDisplay.of(page.indicator()));
            }
            tail.add(ActionRow.of(Picker.select(page, MenuIds.GROUP, token,
                lead.isEmpty() ? "Choose a group…" : "More actions…")));
        }
        tail.add(ActionRow.of(Picker.controls(page, token, false)));

        return new Panel(Kind.PANEL, landingView(lead, heading, quick, tail, notice), null, state, token);
    }

    /**
     * The quick action buttons of one hub.
     *
     * <p>The overlay marks an entry with {@code "quick": true}, and the catalog gives back
     * the marked entries that this reader already sees. A player therefore never reads a
     * button for a GM action.
     *
     * <p>Discord holds five buttons in a row. Every action above {@link #MAX_QUICK_ROWS}
     * rows stays reachable under the "More actions…" select, which lists the whole hub.
     */
    private List<ActionRow> quickRows(MenuHub hub, MenuContext ctx, String token) {
        List<CapabilityView> caps = catalog.quick(hub, ctx);
        if (caps == null || caps.isEmpty()) {
            return List.of();
        }
        int max = Math.min(caps.size(), MAX_QUICK_ROWS * QUICK_PER_ROW);
        if (caps.size() > max) {
            // A quick mark that draws no button is a dropped feature, and a silent one. The
            // overlay marks the entry, the reader can run it, and nothing on the screen says
            // that the button is missing. Say so here, because the drift test cannot: the
            // entry is in the overlay, thus the coverage count is right.
            log.warnf("Hub %s marks %d quick actions and the landing draws %d. %s has no button. "
                    + "Remove a quick mark in overlay.json.",
                hub, caps.size(), max,
                caps.subList(max, caps.size()).stream().map(CapabilityView::id).toList());
        }
        List<ActionRow> out = new ArrayList<>();
        List<Button> row = new ArrayList<>(QUICK_PER_ROW);
        for (int i = 0; i < max; i++) {
            CapabilityView cap = caps.get(i);
            if (!MenuIds.fitsWithTail(MenuIds.QUICK, token, cap.id())) {
                // One long id must not take the landing screen of its hub down. The action
                // stays in reach under the "More actions…" select.
                log.warnf("The quick action button of %s has an id above %d characters, thus hub %s "
                    + "does not draw it.", cap.id(), MenuIds.MAX_LENGTH, hub);
                continue;
            }
            String id = MenuIds.withTail(MenuIds.QUICK, token, cap.id());
            row.add(cap.access().requiresConfirm()
                ? Button.danger(id, quickLabel(cap))
                : Button.primary(id, quickLabel(cap)));
            if (row.size() == QUICK_PER_ROW) {
                out.add(ActionRow.of(row));
                row = new ArrayList<>(QUICK_PER_ROW);
            }
        }
        if (!row.isEmpty()) {
            out.add(ActionRow.of(row));
        }
        return List.copyOf(out);
    }

    /** The text of a quick action button. Discord holds 80 characters on a button. */
    private static String quickLabel(CapabilityView cap) {
        String label = cap.label();
        return label.length() <= Button.LABEL_MAX_LENGTH
            ? label : label.substring(0, Button.LABEL_MAX_LENGTH - 1) + "…";
    }

    /**
     * Joins the block of a hub, the quick action buttons and the group list into one
     * container.
     *
     * <p>The order is: the block, the quick buttons, a separator, and the way into every
     * other action. The quick buttons therefore sit above the line, with the live controls
     * of the hub, and not among the navigation controls.
     *
     * <p>A tree above a Discord limit loses its parts in order of what the user can still
     * reach elsewhere. The block goes first, because a landing screen without its live view
     * still works. The quick buttons go next, because every one of them is also a row of the
     * "More actions…" select. The group list never goes, because a landing screen without
     * its actions is a dead end.
     */
    private static ComponentView landingView(LandingSource.Lead lead, String heading,
                                             List<ActionRow> quick,
                                             List<ContainerChildComponent> tail, String notice) {
        Color accent = lead.accent() == null ? EmbedFactory.COLOR_NORMAL : lead.accent();
        try {
            return ComponentView.of(Container.of(landingChildren(lead, heading, quick, tail, notice))
                .withAccentColor(accent));
        } catch (RuntimeException full) {
            // The reader loses the live view of the hub here, which is the sheet on /sheet
            // and the roster on /encounter. Say why, because the screen itself cannot.
            log.warnf("The landing block does not fit in a message, thus it is not drawn: %s",
                full.getMessage());
            LandingSource.Lead none = LandingSource.Lead.none();
            String fallbackHeading = heading == null ? "" : heading;
            try {
                return ComponentView.of(
                    Container.of(landingChildren(none, fallbackHeading, quick, tail, notice))
                        .withAccentColor(EmbedFactory.COLOR_NORMAL));
            } catch (RuntimeException withQuick) {
                log.warnf("The quick buttons do not fit either, thus the landing shows the "
                    + "action list alone: %s", withQuick.getMessage());
                return ComponentView.of(
                    Container.of(landingChildren(none, fallbackHeading, List.of(), tail, notice))
                        .withAccentColor(EmbedFactory.COLOR_NORMAL));
            }
        }
    }

    private static List<ContainerChildComponent> landingChildren(LandingSource.Lead lead,
                                                                 String heading,
                                                                 List<ActionRow> quick,
                                                                 List<ContainerChildComponent> tail,
                                                                 String notice) {
        List<ContainerChildComponent> children = new ArrayList<>();
        if (notice != null) {
            children.add(TextDisplay.of(notice));
        }
        if (!lead.isEmpty()) {
            children.addAll(lead.children());
        } else if (heading != null && !heading.isBlank()) {
            children.add(TextDisplay.of(heading));
        }
        children.addAll(quick);
        if ((!lead.isEmpty() && !lead.alone()) || !quick.isEmpty()) {
            children.add(Separator.createDivider(Separator.Spacing.SMALL));
        }
        children.addAll(tail);
        return children;
    }

    /** The block of one hub, or an empty block when no source gives one. */
    private LandingSource.Lead lead(MenuHub hub, MenuContext ctx) {
        if (landings == null) {
            return LandingSource.Lead.none();
        }
        LandingSource.Lead found = landings.lead(hub, ctx);
        return found == null ? LandingSource.Lead.none() : found;
    }

    private Panel renderCapabilities(MenuState state, MenuContext ctx, String notice) {
        List<CapabilityView> caps = catalog.list(state.hub(), state.group(), ctx).stream()
            .filter(c -> c.visibleTo(ctx))
            .toList();
        List<PickerItem> items = new ArrayList<>(caps.size());
        for (CapabilityView cap : caps) {
            items.add(PickerItem.of(cap.id(), cap.label(), cap.summary()));
        }
        Picker.Page page = Picker.page(items, state.search(), state.page());
        state = onPage(state, page);
        String token = cache.put(ctx.discordUserId(), ctx.guildId(), state);
        String title = state.hub().title() + " — " + state.group();
        return withNotice(Picker.view(page, title, "Choose an action…",
            MenuIds.CAPABILITY, token, true), notice, token, state);
    }

    private Panel renderPick(MenuState state, MenuContext ctx, String notice) {
        Optional<CapabilityView> found = catalog.find(state.capabilityId(), ctx);
        if (found.isEmpty()) {
            return render(MenuState.landing(state.hub()), ctx, gone());
        }
        FormPlan plan = plan(found.get(), ctx);
        ParamField field = plan.field(state.pick());
        if (field == null || field.source() == null) {
            String token = cache.put(ctx.discordUserId(), ctx.guildId(), state);
            return panel(token, state, notice, "### Nothing to choose",
                "This panel has no list for that value.",
                List.of(ActionRow.of(backButton(token))));
        }
        List<PickerItem> items = catalog.items(field.source(), ctx);
        Picker.Page page = Picker.page(items, state.search(), state.page());
        state = onPage(state, page);
        String token = cache.put(ctx.discordUserId(), ctx.guildId(), state);
        if (field.kind() == FieldKind.PICK_MANY) {
            return renderPickMany(state, field, items, page, token, notice);
        }
        // The feed can hold nothing that the user wants, and a GM sometimes holds the id
        // already. Without this control an empty list is a dead end for a required value.
        List<ActionRow> extra = List.of(ActionRow.of(
            Button.secondary(MenuIds.of(MenuIds.TYPE, token),
                page.isEmpty() ? "Type the value" : "Type it instead")));
        return withNotice(Picker.view(page, field.label(), "Choose one…",
            MenuIds.PICK, token, true, extra), notice, token, state);
    }

    /**
     * The picker screen of a field that takes more than one pick.
     *
     * <p>The picks show under the list, and Done writes them to the field. An empty feed
     * shows a notice and no control that fills the field, because the rows are ids, which
     * no user types.
     */
    private Panel renderPickMany(MenuState state, ParamField field, List<PickerItem> items,
                                 Picker.Page page, String token, String notice) {
        if (items.isEmpty()) {
            return panel(token, state, notice, "### " + field.label(),
                "No " + field.label().toLowerCase(Locale.ROOT) + " are available right now.",
                List.of(ActionRow.of(backButton(token))));
        }
        List<String> picked = FormBuilder.picked(state.param(field.name()));
        String chosen = picked.isEmpty() ? "Nothing chosen yet."
            : "Chosen (" + picked.size() + "): " + labels(items, picked);
        List<ContainerChildComponent> extra = List.of(
            TextDisplay.of(chosen.length() <= MAX_CHOSEN_LENGTH
                ? chosen : chosen.substring(0, MAX_CHOSEN_LENGTH - 1) + "…"),
            ActionRow.of(Button.success(MenuIds.of(MenuIds.DONE, token), "Done")
                .withDisabled(picked.isEmpty())));
        return withNotice(Picker.manyView(page, field.label(), "Choose one or more…",
            MenuIds.PICK_SOME, token, picked, extra), notice, token, state);
    }

    /** The labels of some ids of a feed, joined with commas. An id that the feed lacks shows as it is. */
    private static String labels(List<PickerItem> items, List<String> ids) {
        Map<String, String> byId = new HashMap<>();
        items.forEach(item -> byId.putIfAbsent(item.id(), item.label()));
        return String.join(", ", ids.stream().map(id -> byId.getOrDefault(id, id)).toList());
    }

    private Panel renderForm(MenuState state, MenuContext ctx, String notice) {
        Optional<CapabilityView> found = catalog.find(state.capabilityId(), ctx);
        if (found.isEmpty()) {
            return render(MenuState.landing(state.hub()), ctx, gone());
        }
        CapabilityView cap = found.get();
        FormPlan plan = plan(cap, ctx);
        ParamField pending = firstMissingPick(plan, state);
        String parent = parentOfAction(plan, state, ctx);
        if (pending != null) {
            // The picker takes the parent of the form, not the form. The form would send
            // the user to the same picker again, and Back would never leave it.
            return render(state.toPick(pending.name(), earlierPicker(plan, state, pending, parent, ctx)),
                ctx, notice);
        }
        state = state.withBack(parent);
        String token = cache.put(ctx.discordUserId(), ctx.guildId(), state);

        List<String> problems = FormBuilder.validate(plan, state.params());
        int steps = FormBuilder.stepCount(plan);
        boolean more = state.formStep() < steps;

        List<ContainerChildComponent> children = new ArrayList<>();
        if (notice != null) {
            children.add(TextDisplay.of(notice));
        }
        children.add(TextDisplay.of("### " + cap.label()));
        if (!cap.summary().isBlank()) {
            children.add(TextDisplay.of(cap.summary()));
        }
        children.add(Separator.createDivider(Separator.Spacing.SMALL));
        children.add(TextDisplay.of(values(plan, state, ctx)));
        if (!problems.isEmpty()) {
            children.add(TextDisplay.of(stillNeeded(problems)));
        }
        if (cap.access().requiresConfirm()) {
            children.add(TextDisplay.of("This action changes the world and cannot be undone."));
        }
        if (!plan.pickFields().isEmpty()) {
            children.add(ActionRow.of(Picker.select(
                Picker.page(pickItems(plan, state, ctx), null, 0), MenuIds.CHOOSE, token, "Change a chosen entry…")));
        }
        children.add(ActionRow.of(formButtons(token, plan, cap, problems, more, steps, state)));
        ComponentView view = ComponentView.of(
            Container.of(children).withAccentColor(EmbedFactory.COLOR_NORMAL));
        return new Panel(Kind.PANEL, view, null, state, token);
    }

    /**
     * The parent of a picker that the menu opens before the form.
     *
     * <p>The first picker of an action takes the parent of the form. A later picker takes the
     * picker before it, with every collected value. Thus Back on the second list of Measure a
     * distance shows the first list again, and the user can correct the first pick. Each
     * earlier picker is one stored state, and its parent is the picker before it.
     */
    private String earlierPicker(FormPlan plan, MenuState state, ParamField pending, String parent,
                                 MenuContext ctx) {
        for (ParamField field : plan.pickFields()) {
            if (field.name().equals(pending.name())) {
                break;
            }
            if (state.param(field.name()) != null) {
                parent = cache.put(ctx.discordUserId(), ctx.guildId(), state.toPick(field.name(), parent));
            }
        }
        return parent;
    }

    /**
     * The screen that opened the action of a form state.
     *
     * <p>A form that follows a pick carries the parent of that picker, which can be an earlier
     * picker of the same action. A chain of pickers that starts there would show that picker
     * two times, and Back on the form screen would show a picker.
     */
    private String parentOfAction(FormPlan plan, MenuState state, MenuContext ctx) {
        String parent = state.backToken();
        for (int i = 0; i < plan.pickFields().size() && MenuStateCache.stepOf(parent) == MenuStep.PICK; i++) {
            Optional<MenuState> picker = cache.resolve(parent, ctx.discordUserId(), ctx.guildId())
                .filter(up -> Objects.equals(up.capabilityId(), state.capabilityId()));
            if (picker.isEmpty()) {
                break;
            }
            parent = picker.get().backToken();
        }
        return parent;
    }

    private List<Button> formButtons(String token, FormPlan plan, CapabilityView cap,
                                     List<String> problems, boolean more, int steps, MenuState state) {
        List<Button> buttons = new ArrayList<>(4);
        if (more) {
            String label = steps > 1
                ? "Open form (" + (state.formStep() + 1) + " of " + steps + ")"
                : "Open form";
            buttons.add(Button.primary(MenuIds.of(MenuIds.OPEN, token), label));
        } else if (steps > 0) {
            buttons.add(Button.secondary(MenuIds.of(MenuIds.EDIT, token), "Edit values"));
        }
        if (problems.isEmpty()) {
            Button run = cap.access().requiresConfirm()
                ? Button.danger(MenuIds.of(MenuIds.RUN, token), "Confirm and run")
                : Button.success(MenuIds.of(MenuIds.RUN, token), "Run");
            buttons.add(run);
        }
        buttons.add(state.hasBack() ? backButton(token) : closeButton(token));
        return buttons;
    }

    private Panel modal(MenuState state, int step, String token, MenuContext ctx) {
        Optional<CapabilityView> found = catalog.find(state.capabilityId(), ctx);
        if (found.isEmpty()) {
            return render(MenuState.landing(state.hub()), ctx, gone());
        }
        FormPlan plan = plan(found.get(), ctx);
        if (FormBuilder.fieldsOf(plan, step).isEmpty()) {
            return render(state, ctx, null);
        }
        Modal modal = FormBuilder.build(plan, step, MenuIds.of(MenuIds.FORM_MODAL, token),
            state.params());
        return new Panel(Kind.MODAL, null, modal, state, token);
    }

    /**
     * The picker step that the menu must run before the form.
     *
     * <p>A required picker always counts. One optional picker counts as well, while the
     * menu has collected nothing: an action such as Switch scene names its scene as an
     * optional body value, and a screen that asks the user to open a list they must open
     * anyway is a click that says nothing. A plan with more than one picker keeps the form
     * screen, because the user must read which list they are in.
     */
    private ParamField firstMissingPick(FormPlan plan, MenuState state) {
        for (ParamField field : plan.pickFields()) {
            if (field.required() && state.param(field.name()) == null) {
                return field;
            }
        }
        List<ParamField> picks = plan.pickFields();
        if (picks.size() == 1 && state.params().isEmpty() && state.formStep() == 0
                && plan.modalFields().isEmpty()) {
            return picks.get(0);
        }
        return null;
    }

    /** True when the plan holds a picker step that no value fills yet. */
    private static boolean unfilledPick(FormPlan plan, MenuState state) {
        for (ParamField field : plan.pickFields()) {
            if (state.param(field.name()) == null) {
                return true;
            }
        }
        return false;
    }

    /** True when the plan holds a required picker step that no value fills yet. */
    private static boolean unfilledRequiredPick(FormPlan plan, MenuState state) {
        for (ParamField field : plan.pickFields()) {
            if (field.required() && state.param(field.name()) == null) {
                return true;
            }
        }
        return false;
    }

    /**
     * The state on the page that the screen shows.
     *
     * <p>A list can be shorter than the page that a click asked for. The state then keeps the
     * page that the screen shows, thus Previous moves one page from there.
     */
    private static MenuState onPage(MenuState state, Picker.Page page) {
        return state.page() == page.index() ? state : state.withPage(page.index());
    }

    private List<PickerItem> pickItems(FormPlan plan, MenuState state, MenuContext ctx) {
        List<PickerItem> items = new ArrayList<>();
        for (ParamField field : plan.pickFields()) {
            String value = state.param(field.name());
            items.add(PickerItem.of(field.name(), field.label(),
                value == null ? "not chosen" : shown(field, value, ctx)));
        }
        return items;
    }

    /** The text of one collected value: the row labels of a picker, else the choice label. */
    private String shown(ParamField field, String value, MenuContext ctx) {
        if (field.source() == null) {
            return field.labelOf(value);
        }
        List<String> ids = field.kind().takesList() ? FormBuilder.picked(value) : List.of(value);
        return labels(catalog.items(field.source(), ctx), ids);
    }

    private String values(FormPlan plan, MenuState state, MenuContext ctx) {
        if (plan.isEmpty()) {
            return "This action needs no input.";
        }
        StringBuilder sb = new StringBuilder();
        for (ParamField field : plan.fields()) {
            String value = state.param(field.name());
            sb.append("**").append(field.label()).append("**: ")
              .append(value == null ? "—" : cut(shown(field, value, ctx), MAX_VALUE_LENGTH))
              .append('\n');
        }
        return cut(sb.toString().stripTrailing(), MAX_VALUES_LENGTH);
    }

    private static String stillNeeded(List<String> problems) {
        return cut("Still needed:\n- " + String.join("\n- ", problems), MAX_PROBLEMS_LENGTH);
    }

    private static String cut(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }

    private String groupOf(MenuState state, String key, MenuContext ctx) {
        for (String group : catalog.groups(state.hub(), ctx)) {
            if (clamp(group).equals(key)) {
                return group;
            }
        }
        return key;
    }

    private Panel withNotice(ComponentView view, String notice, String token, MenuState state) {
        if (notice == null) {
            return new Panel(Kind.PANEL, view, null, state, token);
        }
        List<ContainerChildComponent> children = new ArrayList<>();
        children.add(TextDisplay.of(notice));
        ComponentView merged = ComponentView.of(
            Container.of(children).withAccentColor(EmbedFactory.COLOR_WARN));
        List<MessageTopLevelComponent> all = new ArrayList<>();
        all.addAll(merged.components());
        all.addAll(view.components());
        return new Panel(Kind.PANEL, ComponentView.of(all), null, state, token);
    }

    private Panel panel(String token, MenuState state, String notice, String heading,
                        String body, List<ActionRow> rows) {
        List<ContainerChildComponent> children = new ArrayList<>();
        if (notice != null) {
            children.add(TextDisplay.of(notice));
        }
        children.add(TextDisplay.of(heading));
        children.add(TextDisplay.of(body));
        children.addAll(rows);
        return new Panel(Kind.PANEL, ComponentView.of(
            Container.of(children).withAccentColor(EmbedFactory.COLOR_NORMAL)), null, state, token);
    }

    private static Button backButton(String token) {
        return Button.secondary(MenuIds.of(MenuIds.BACK, token), "Back");
    }

    private static Button closeButton(String token) {
        return Button.secondary(MenuIds.of(MenuIds.CLOSE, token), "Close");
    }

    private static ComponentView text(String body) {
        return ComponentView.of(Container.of(TextDisplay.of(body)));
    }

    private static String expiredNotice(MenuHub hub) {
        return "That panel expired. This is the top of `" + hub.command() + "`.";
    }

    private static String stale() {
        return "That control is from an older panel. Choose again on this panel.";
    }

    private static String gone() {
        return "That action is no longer open to you.";
    }

    private static String clamp(String value) {
        return value.length() <= PickerItem.MAX_VALUE_LENGTH
            ? value : value.substring(0, PickerItem.MAX_VALUE_LENGTH);
    }
}
