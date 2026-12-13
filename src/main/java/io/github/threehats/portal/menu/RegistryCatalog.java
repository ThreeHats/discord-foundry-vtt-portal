package io.github.threehats.portal.menu;

import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.capability.CapabilityEntry;
import io.github.threehats.portal.capability.CapabilityRegistry;
import io.github.threehats.portal.capability.FieldKind;
import io.github.threehats.portal.capability.GrantedScopes;
import io.github.threehats.portal.capability.ParamPlan.FormField;
import io.github.threehats.portal.capability.ParamPlan.PickerStep;
import io.github.threehats.portal.capability.ParamPlan;
import io.github.threehats.portal.capability.ReaderFilter;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.menu.feed.ChoiceListSource;
import io.github.threehats.portal.menu.feed.RelayPickerFeeds;
import io.github.threehats.portal.menu.feed.TextPickers;
import io.github.threehats.portal.persistence.GuildConfig;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What the navigator reads from the capability registry and the picker feeds.
 *
 * <p>The registry holds the rows and decides what a reader may see. The menu draws them. The
 * {@link ReaderFilter} here always comes from a {@link MenuContext}, and every list comes back
 * in the order that the menu shows.
 */
@ApplicationScoped
public class RegistryCatalog {

    /** The text in a choice list name that stands for the game system id of the world. */
    static final String SYSTEM_TOKEN = "{system}";

    /** How many characters of an id tell two options of the same label apart. */
    private static final int SHORT_ID_LENGTH = 6;

    @Inject
    CapabilityRegistry registry;

    @Inject
    ChoiceListSource choiceLists;

    @Inject
    RelayPickerFeeds pickerFeeds;

    /** For a test, which builds the registry without CDI. */
    public static RegistryCatalog of(CapabilityRegistry registry, ChoiceListSource lists, RelayPickerFeeds feeds) {
        RegistryCatalog catalog = new RegistryCatalog();
        catalog.registry = registry;
        catalog.choiceLists = lists;
        catalog.pickerFeeds = feeds;
        return catalog;
    }

    /**
     * The group labels of one hub, in menu order.
     *
     * <p>A group with no visible capability does not appear. The navigator pages the list.
     */
    public List<String> groups(MenuHub hub, MenuContext ctx) {
        return registry.groups(hub, filter(ctx));
    }

    /**
     * Every capability that this reader may run, in menu order.
     *
     * <p>{@code /do} searches this list. The filter is the same one that the menu uses, so
     * the command offers exactly the actions that the menu shows.
     */
    public List<CapabilityView> all(MenuContext ctx) {
        List<CapabilityView> out = new ArrayList<>();
        for (CapabilityEntry entry : registry.list(filter(ctx))) {
            out.add(view(entry));
        }
        return List.copyOf(out);
    }

    /**
     * The capabilities of one group, in menu order. The list holds only the entries that
     * {@link CapabilityView#visibleTo} accepts, and the navigator pages it.
     */
    public List<CapabilityView> list(MenuHub hub, String group, MenuContext ctx) {
        List<CapabilityView> out = new ArrayList<>();
        for (CapabilityEntry entry : registry.list(hub, group, filter(ctx))) {
            out.add(view(entry));
        }
        return List.copyOf(out);
    }

    /**
     * The landing screen buttons of one hub.
     *
     * <p>The list starts from {@code registry.list(hub, filter(ctx))}, which is the same
     * filtered list that the group screens draw. A button therefore obeys the access level,
     * the granted scopes and the world system exactly as a menu row does, and a player never
     * reads a button for a GM action. The overlay marks an entry with {@code "quick": true}. See
     * {@link QuickActions}.
     */
    public List<CapabilityView> quick(MenuHub hub, MenuContext ctx) {
        List<CapabilityEntry> found = new ArrayList<>();
        for (CapabilityEntry entry : registry.list(hub, filter(ctx))) {
            if (QuickActions.isQuick(entry.capability().id())) {
                found.add(entry);
            }
        }
        found.sort(Comparator.comparingInt(e -> QuickActions.order(e.capability().id())));
        List<CapabilityView> out = new ArrayList<>(found.size());
        for (CapabilityEntry entry : found) {
            out.add(view(entry));
        }
        return List.copyOf(out);
    }

    /**
     * One capability by id.
     *
     * <p>The result is empty when the id is not known, or when the user does not see it. The
     * navigator calls this before it opens a form, which stops a stale token from reaching a
     * capability that the user lost access to.
     */
    public Optional<CapabilityView> find(String capabilityId, MenuContext ctx) {
        return registry.lookup(capabilityId, filter(ctx)).map(RegistryCatalog::view);
    }

    /**
     * True when the first screen of a capability can be a modal.
     *
     * <p>The answer comes from the registry alone, with no call to the relay. A caller reads
     * it before the acknowledgement, because a modal must be the first answer to a click and
     * Discord gives a click three seconds. A capability with a confirm step, with no modal
     * field or with a picker step always starts on a panel, thus the caller can acknowledge
     * before the picker reads its list.
     */
    public boolean mayStartWithModal(CapabilityView capability) {
        CapabilityEntry entry = registry.find(capability.id());
        if (entry == null || capability.access().requiresConfirm() || !entry.plan().pickers().isEmpty()) {
            return false;
        }
        for (FormField field : entry.plan().fields()) {
            if (field.kind() == FieldKind.TEXT
                    && TextPickers.sourceFor(capability.id(), field.name()) != null) {
                return false;
            }
        }
        return !entry.plan().fields().isEmpty();
    }

    /**
     * The label of a field that the paged picker fills with one pick, or null when the
     * capability has no such field.
     *
     * <p>The answer comes from the registry alone, with no call to the relay. The "Type the
     * value" control reads it before the acknowledgement, because its answer is a modal.
     */
    public String pickerLabel(CapabilityView capability, String name) {
        CapabilityEntry entry = registry.find(capability.id());
        if (entry == null || name == null) {
            return null;
        }
        for (PickerStep step : entry.plan().pickers()) {
            if (step.name().equals(name)) {
                return step.label();
            }
        }
        for (FormField field : entry.plan().fields()) {
            if (field.name().equals(name) && field.kind() == FieldKind.TEXT
                    && TextPickers.sourceFor(capability.id(), name) != null) {
                return field.label();
            }
        }
        return null;
    }

    /**
     * The lists of the relay that the modal fields of one capability show.
     *
     * <p>A control whose first answer is a form reads these lists with a time limit, on a
     * thread of its own, and gives them to {@link #plan(CapabilityView, MenuContext, FormLists)}.
     * The plan then reads no list from the relay.
     *
     * @param feeds   the rows of each multi select, by feed name
     * @param choices the options of each choice list that the relay holds, by list name
     */
    public record FormLists(Map<String, List<PickerItem>> feeds, Map<String, List<Modals.Choice>> choices) {

        /** No list. Each list of the relay then counts as empty. */
        public static final FormLists NONE = new FormLists(Map.of(), Map.of());

        public FormLists {
            feeds = Map.copyOf(feeds);
            choices = Map.copyOf(choices);
        }
    }

    /**
     * True when a modal field of the capability shows a list that the relay holds.
     *
     * <p>The answer comes from the registry alone, with no call to the relay.
     */
    public boolean formReadsRelay(CapabilityView capability, MenuContext ctx) {
        CapabilityEntry entry = registry.find(capability.id());
        if (entry == null) {
            return false;
        }
        for (FormField field : entry.plan().fields()) {
            if (field.kind() == FieldKind.MULTI || relayList(field, ctx) != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * True when the capability has a multi select. Its rows are ids, which no user types, thus
     * its form cannot open before the list arrives.
     */
    public boolean hasMultiSelect(CapabilityView capability) {
        CapabilityEntry entry = registry.find(capability.id());
        return entry != null
                && entry.plan().fields().stream().anyMatch(field -> field.kind() == FieldKind.MULTI);
    }

    /**
     * Reads the lists of the relay that the modal fields of one capability show.
     *
     * <p>The read uses no database, thus a thread with no request context can call it. Each
     * list also goes into the store of its feed, thus a read that ends late serves the next
     * click.
     *
     * @param guild the relay settings of the guild of the reader
     */
    public FormLists formLists(CapabilityView capability, MenuContext ctx, GuildConfig guild) {
        CapabilityEntry entry = registry.find(capability.id());
        if (entry == null) {
            return FormLists.NONE;
        }
        Map<String, List<PickerItem>> feeds = new HashMap<>();
        Map<String, List<Modals.Choice>> choices = new HashMap<>();
        for (FormField field : entry.plan().fields()) {
            if (field.kind() == FieldKind.MULTI && field.source() != null) {
                List<PickerItem> rows = pickerFeeds.items(field.source(), ctx, guild);
                feeds.put(field.source(), rows == null ? List.of() : rows);
            }
            String list = relayList(field, ctx);
            if (list != null) {
                List<Modals.Choice> options = choiceLists.resolve(list, ctx, guild);
                choices.put(list, options == null ? List.of() : options);
            }
        }
        return new FormLists(feeds, choices);
    }

    /** The name of the choice list of a field when the relay holds that list, or null. */
    private String relayList(FormField field, MenuContext ctx) {
        if (field.kind() != FieldKind.CHOICE && field.kind() != FieldKind.SUGGEST) {
            return null;
        }
        String name = listName(field.choices(), ctx);
        return name != null && choiceLists != null && choiceLists.fromRelay(name) ? name : null;
    }

    /** A choice list name with the game system id of the world in it, or null when that id is not known. */
    private static String listName(String name, MenuContext ctx) {
        if (name == null || !name.contains(SYSTEM_TOKEN)) {
            return name;
        }
        return ctx.system() == null ? null : name.replace(SYSTEM_TOKEN, ctx.system());
    }

    /** The options of one choice list. A list of the relay comes from {@code lists} when the caller read them. */
    private List<Modals.Choice> options(String name, MenuContext ctx, FormLists lists) {
        if (lists != null && choiceLists.fromRelay(name)) {
            return lists.choices().getOrDefault(name, List.of());
        }
        return choiceLists.resolve(name, ctx);
    }

    /**
     * The inputs that a capability needs, ready for a modal. The plan holds only the inputs
     * that the user gives, not the ones that the executor fills from context.
     */
    public FormPlan plan(CapabilityView capability, MenuContext ctx) {
        return plan(capability, ctx, null);
    }

    /**
     * The inputs that a capability needs, with the lists of the relay that the caller read.
     *
     * @param lists the lists from {@link #formLists}, or null to read each list here. With a
     *              value, the method reads no list from the relay, and a list that the value
     *              does not hold counts as empty
     */
    public FormPlan plan(CapabilityView capability, MenuContext ctx, FormLists lists) {
        CapabilityEntry entry = registry.find(capability.id());
        if (entry == null) return new FormPlan(capability.id(), capability.label(), List.of());

        List<ParamField> fields = new ArrayList<>();
        // A picker runs before the first modal, so those fields come first.
        for (PickerStep step : entry.plan().pickers()) {
            fields.add(new ParamField(
                    step.name(), FieldKind.PICK, step.label(), step.required(), List.of(), step.source()));
        }
        List<ParamField> modal = new ArrayList<>();
        // A suggest select with no suggestion leaves its text input alone, under the label
        // of the parameter.
        Map<String, String> bare = new HashMap<>();
        for (FormField field : entry.plan().fields()) {
            FieldKind kind = field.kind();
            if (kind == FieldKind.SUGGEST) {
                List<Modals.Choice> suggested = suggestions(field.choices(), ctx, lists);
                if (suggested.isEmpty()) {
                    bare.put(field.object(), field.label());
                    continue;
                }
                modal.add(new ParamField(field.name(), FieldKind.SUGGEST, field.label(), false, suggested,
                        null, field.object(), field.objectRequired(), null, null));
                continue;
            }
            if (field.object() != null && bare.containsKey(field.object())) {
                modal.add(new ParamField(field.name(), FieldKind.TEXT, bare.get(field.object()), false,
                        List.of(), null, field.object(), field.objectRequired(), null, null));
                continue;
            }
            // A text field whose value is an id or a name that the relay can list becomes a
            // picker. See TextPickers. A picker step runs before the modal, so the upgraded
            // field joins the picker block and not the form block.
            String feed = kind == FieldKind.TEXT
                    ? TextPickers.sourceFor(capability.id(), field.name()) : null;
            if (feed != null) {
                fields.add(new ParamField(field.name(), FieldKind.PICK, field.label(),
                        field.required(), List.of(), feed));
                continue;
            }
            // A select holds 25 options, thus a longer feed goes to the paged picker, which
            // searches the whole list. An empty feed goes there as well: its rows are ids,
            // which no user types, and the picker says that the list is empty.
            List<PickerItem> rows = kind != FieldKind.MULTI ? List.of()
                    : lists != null ? lists.feeds().getOrDefault(field.source(), List.of())
                    : pickerFeeds.items(field.source(), ctx);
            if (kind == FieldKind.MULTI
                    && (rows.isEmpty() || rows.size() > FormBuilder.MAX_CHOICES)) {
                fields.add(ParamField.pickMany(field.name(), field.label(), field.source()));
                continue;
            }
            List<Modals.Choice> choices = switch (kind) {
                case CHOICE -> options(field.choices(), ctx, lists);
                case MULTI -> feedChoices(rows);
                default -> List.of();
            };
            // A live choice list, such as the status effects of the world, comes from the
            // relay and can arrive empty. A select with no option cannot open, so the field
            // falls back to a text input. The option is a word, thus the user can type it.
            FieldKind safe = kind == FieldKind.CHOICE && choices.isEmpty() ? FieldKind.TEXT : kind;
            modal.add(new ParamField(
                    field.name(),
                    safe,
                    field.label(),
                    field.required(),
                    choices,
                    null,
                    field.object(),
                    field.objectRequired(),
                    field.min(),
                    field.max()));
        }
        fields.addAll(modal);
        return new FormPlan(capability.id(), capability.label(), List.copyOf(fields));
    }

    /**
     * The options of a suggest select: the named list, then "Other".
     *
     * <p>The text {@code {system}} in the name stands for the game system id of the world. When
     * that id is not known, or when the list is empty, the form shows the text input alone.
     */
    private List<Modals.Choice> suggestions(String name, MenuContext ctx, FormLists lists) {
        String resolved = listName(name, ctx);
        if (resolved == null) return List.of();
        List<Modals.Choice> listed = options(resolved, ctx, lists);
        if (listed.isEmpty()) return List.of();
        List<Modals.Choice> out = new ArrayList<>(listed.subList(0, Math.min(listed.size(), FormBuilder.MAX_CHOICES - 1)));
        out.add(Modals.Choice.of(ParamPlan.OTHER_CHOICE, "Other", "Type the value in the next field"));
        return List.copyOf(out);
    }

    /**
     * The options of a multi select, from the rows of a picker feed.
     *
     * <p>An option label holds 100 characters, thus a longer one is cut. The detail of a row
     * shows under its label. Two rows with the same label, such as two tokens named "Goblin",
     * get the start of their id after the label, so the reader can tell them apart, and the
     * confirm text names each pick.
     */
    private static List<Modals.Choice> feedChoices(List<PickerItem> items) {
        Map<String, Integer> seen = new HashMap<>();
        for (PickerItem item : items) {
            seen.merge(item.label(), 1, Integer::sum);
        }
        List<Modals.Choice> out = new ArrayList<>();
        for (PickerItem item : items) {
            String suffix = seen.get(item.label()) > 1 ? " (" + shortId(item.id()) + ")" : "";
            int room = PickerItem.MAX_VALUE_LENGTH - suffix.length();
            String label = item.label().length() <= room
                    ? item.label() : item.label().substring(0, room - 1) + "…";
            out.add(Modals.Choice.of(item.id(), label + suffix, item.detail()));
        }
        return List.copyOf(out);
    }

    /** The start of the last part of an id, for example {@code a1b2c3} of {@code Scene.s.Token.a1b2c3d4}. */
    private static String shortId(String id) {
        String last = id.substring(id.lastIndexOf('.') + 1);
        return last.length() <= SHORT_ID_LENGTH ? last : last.substring(0, SHORT_ID_LENGTH);
    }

    /**
     * Every row of one picker feed. The picker pages and searches on the bot, so a search
     * reads every row and not only the first 25.
     */
    public List<PickerItem> items(String source, MenuContext ctx) {
        return pickerFeeds.items(source, ctx);
    }

    /** The reader's filter. A GM sees a GM entry, a player does not, and an unlinked reader sees none. */
    private static ReaderFilter filter(MenuContext ctx) {
        AccessLevel access = ctx.gm() ? AccessLevel.GM : AccessLevel.PLAYER;
        GrantedScopes scopes = ctx.scopes() == null || ctx.scopes().isEmpty()
                ? GrantedScopes.unknown()
                : GrantedScopes.of(ctx.scopes());
        return new ReaderFilter(access, scopes, ctx.system(), ctx.foundryUserId() != null);
    }

    private static CapabilityView view(CapabilityEntry entry) {
        return new CapabilityView(
                entry.capability().id(),
                entry.overlay().label(),
                entry.overlay().hub(),
                entry.overlay().group(),
                entry.overlay().access(),
                entry.overlay().system(),
                entry.overlay().render(),
                entry.capability().scope(),
                entry.capability().summary());
    }
}
