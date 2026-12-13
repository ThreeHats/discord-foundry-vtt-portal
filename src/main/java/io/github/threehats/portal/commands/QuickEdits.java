package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.capability.CapabilityException;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.format.RelayText;
import io.github.threehats.portal.interaction.AttachmentInput;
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
import io.github.threehats.portal.menu.feed.RelayQuery;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.attachmentupload.AttachmentUpload;
import net.dv8tion.jda.api.components.container.Container;
import net.dv8tion.jda.api.components.container.ContainerChildComponent;
import net.dv8tion.jda.api.components.label.Label;
import net.dv8tion.jda.api.components.selections.SelectMenu;
import net.dv8tion.jda.api.components.selections.SelectOption;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.components.textdisplay.TextDisplay;
import net.dv8tion.jda.api.components.textinput.TextInputStyle;
import net.dv8tion.jda.api.modals.Modal;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Quick edits, the controls of {@code /world} that change one field of a world document.
 *
 * <p>Rename, Set image and Set ownership work on actors, items, journal entries, scenes,
 * roll tables and playlists. Each one sends {@code PUT /update} with a {@code data}
 * object that holds exactly one field: {@code name}, the image field of the type, or
 * {@code ownership}. Thus {@code put_update} stays out of the generic menu, which would let a
 * caller write any field.
 *
 * <p>The owner of a document can rename it and set its image. The bot reads the document
 * before the write and refuses a player who does not own it. Set ownership is for a GM. A
 * journal entry and a playlist have no image field, thus Set image does not offer them.
 *
 * <ul>
 *   <li>{@code world:qe:{op}}: the control, and the form of the type and the name filter</li>
 *   <li>{@code world:qe:d:{op}}: the select of the documents</li>
 *   <li>{@code world:qe:e:{op}:{uuid}}: the form of the new name or the new image</li>
 *   <li>{@code world:qe:u:{uuid}}: the select of the Foundry user, for Set ownership</li>
 *   <li>{@code world:qe:l:{uuid}:{userId}}: the select of the ownership level</li>
 * </ul>
 */
@ApplicationScoped
public class QuickEdits implements HubNavigation.HubLocal {

    /** The first part of every id that this class owns. */
    public static final String PREFIX = "world:qe";

    static final String PICK = PREFIX + ":d:";
    static final String EDIT = PREFIX + ":e:";
    static final String USER_PICK = PREFIX + ":u:";
    static final String LEVEL_PICK = PREFIX + ":l:";

    static final String TYPE_FIELD = "type";
    static final String FILTER_FIELD = "filter";
    static final String NAME_FIELD = "name";
    static final String URL_FIELD = "url";
    static final String FILE_FIELD = "file";

    static final int MAX_NAME = 100;
    static final int MAX_URL = 1000;

    /** The search reads more rows than a select holds, because the owner filter runs after the limit. */
    static final int SEARCH_LIMIT = 500;

    private static final Pattern FOUNDRY_ID = Pattern.compile("[A-Za-z0-9]{16}");

    /** One quick edit. */
    enum Op {
        RENAME("rename", "Rename", AccessLevel.PLAYER, "Gives a world document a new name.",
            List.of("search", "entity:read")),
        IMAGE("image", "Set image", AccessLevel.PLAYER,
            "Gives a world document a new image from a URL or an attached file.",
            List.of("search", "entity:read")),
        OWNER("owner", "Set ownership", AccessLevel.GM,
            "Sets the ownership level of one Foundry user on a world document.",
            List.of("search", "user:read"));

        final String key;
        final String label;
        final LocalAction action;

        Op(String key, String label, AccessLevel access, String summary, List<String> moreScopes) {
            this.key = key;
            this.label = label;
            this.action = new LocalAction(PREFIX + ":" + key, MenuHub.WORLD, "Quick edits", label, access,
                summary, null, "entity:write", moreScopes);
        }

        String id() {
            return action.id();
        }

        List<DocType> types() {
            return this == IMAGE
                ? Arrays.stream(DocType.values()).filter(DocType::hasImage).toList()
                : List.of(DocType.values());
        }

        static Optional<Op> byKey(String key) {
            return Arrays.stream(values()).filter(op -> op.key.equals(key)).findFirst();
        }

        static Optional<Op> byId(String id) {
            return Arrays.stream(values()).filter(op -> op.id().equals(id)).findFirst();
        }
    }

    /**
     * A world document type that quick edits reach.
     *
     * <p>Macro is not a type here. The module refuses a write to a macro unless the key has
     * the scope {@code macro:write}, and the key request does not ask for that scope, because
     * it lets a key store code.
     */
    enum DocType {
        ACTOR("Actor", "Actor"),
        ITEM("Item", "Item"),
        JOURNAL("JournalEntry", "Journal entry"),
        SCENE("Scene", "Scene"),
        TABLE("RollTable", "Roll table"),
        PLAYLIST("Playlist", "Playlist");

        private static final Pattern WORLD_UUID = Pattern.compile("([A-Za-z]+)\\.([A-Za-z0-9]{16})");

        final String name;
        final String label;

        DocType(String name, String label) {
            this.name = name;
            this.label = label;
        }

        boolean hasImage() {
            return this != JOURNAL && this != PLAYLIST;
        }

        /** The {@code data} object that sets the image. A scene keeps its image in {@code background.src}. */
        Map<String, Object> imageData(String src) {
            return this == SCENE ? Map.of("background", Map.of("src", src)) : Map.of("img", src);
        }

        static Optional<DocType> byName(String name) {
            return Arrays.stream(values()).filter(t -> t.name.equals(name)).findFirst();
        }

        /**
         * The type of a world document uuid, such as {@code Actor.0123456789abcdef}.
         *
         * <p>An embedded document, a compendium entry and any other type give empty. A uuid
         * comes back from the client, thus this test is what keeps the edit on these six
         * types.
         */
        static Optional<DocType> ofUuid(String uuid) {
            if (uuid == null) return Optional.empty();
            Matcher m = WORLD_UUID.matcher(uuid);
            return m.matches() ? byName(m.group(1)) : Optional.empty();
        }
    }

    /** A Foundry ownership level. */
    enum Level {
        NONE(0, "None"),
        LIMITED(1, "Limited"),
        OBSERVER(2, "Observer"),
        OWNER(3, "Owner");

        final int value;
        final String label;

        Level(int value, String label) {
            this.value = value;
            this.label = label;
        }

        static Optional<Level> byValue(String value) {
            return Arrays.stream(values()).filter(l -> Integer.toString(l.value).equals(value)).findFirst();
        }
    }

    public static final List<LocalAction> ACTIONS =
        Arrays.stream(Op.values()).map(op -> op.action).toList();

    @Inject GuildContextService guildCtx;
    @Inject LinkLookup links;
    @Inject FoundryRelayClient relay;
    @Inject AttachmentInput attachments;

    // ----------------------------------------------------------- declaration

    @Override
    public MenuHub hub() {
        return MenuHub.WORLD;
    }

    @Override
    public List<LocalAction> localActions() {
        return ACTIONS;
    }

    /** Opens the form of the document type and the name filter. */
    @Override
    public boolean runLocal(BotInteraction event, String actionId) {
        Optional<Op> found = Op.byId(actionId);
        if (found.isEmpty()) {
            return false;
        }
        Op op = found.get();
        // The menu shows Set ownership to a GM alone. That is not the boundary: an id comes
        // back from the client, and a user can replay one.
        if (op.action.access() == AccessLevel.GM && !guildCtx.requireFoundryGm(event, op.label)) {
            return true;
        }
        List<Modals.Choice> types = op.types().stream().map(t -> Modals.Choice.of(t.name, t.label)).toList();
        Modal modal = Modal.create(LocalModals.id(op.id(), event), op.label)
            .addComponents(
                Modals.select(TYPE_FIELD, "Document type", types, true),
                Modals.field(FILTER_FIELD, "Name contains (all documents if empty)", TextInputStyle.SHORT,
                    false, MAX_NAME))
            .build();
        LocalModals.askOrButton(event, op.label, modal, op.id());
        return true;
    }

    // ---------------------------------------------------------------- routing

    /** Answers every form that this class opens. */
    public void handleModal(BotModalInteraction event) {
        String id = LocalModals.actionId(event.getModalId());
        if (id == null) return;
        if (id.startsWith(EDIT)) {
            handleEdit(event, id.substring(EDIT.length()));
        } else {
            Op.byId(id).ifPresent(op -> handleFilter(event, op));
        }
    }

    /** Answers every select that this class sends. */
    public void handleSelect(BotSelectInteraction event) {
        String id = event.getComponentId();
        if (id.startsWith(PICK)) {
            handlePick(event, id.substring(PICK.length()));
        } else if (id.startsWith(USER_PICK)) {
            handleUserPick(event, id.substring(USER_PICK.length()));
        } else if (id.startsWith(LEVEL_PICK)) {
            handleLevelPick(event, id.substring(LEVEL_PICK.length()));
        }
    }

    // ------------------------------------------------------------- documents

    /** Reads the type and the filter, and offers the documents that match. */
    private void handleFilter(BotModalInteraction event, Op op) {
        BotInteraction as = SyntheticInteraction.from(event).ephemeral().build();
        Optional<GuildConfig> guildOpt = guildCtx.resolve(as);
        LocalModals.acknowledge(event);
        if (guildOpt.isEmpty()) return;
        GuildConfig guild = guildOpt.get();
        Optional<String> user = links.require(guild, as);
        if (user.isEmpty()) return;
        boolean gmOnly = op.action.access() == AccessLevel.GM;
        if (gmOnly && !guildCtx.requireFoundryGm(as, op.label)) {
            return;
        }
        boolean gm = gmOnly || guildCtx.isFoundryGm(as);
        Optional<DocType> type = DocType.byName(event.getValue(TYPE_FIELD)).filter(op.types()::contains);
        if (type.isEmpty()) {
            as.getHook().sendEphemeral(EmbedFactory.error(op.label, "Choose a document type in the form."));
            return;
        }
        String filter = event.getValue(FILTER_FIELD);
        JsonNode answer;
        try {
            answer = relay.get(guild, "/search", searchQuery(type.get(), filter, user.get(), gm));
        } catch (RuntimeException e) {
            as.getHook().sendEphemeral(EmbedFactory.error(op.label,
                RelayText.reasonOr(e, "The bot could not read the documents of the world.")));
            return;
        }
        Choices choices = documentChoices(answer, type.get(), op);
        if (choices.options().isEmpty()) {
            as.getHook().sendEphemeral(EmbedFactory.error(op.label, gm
                ? "The world has no " + type.get().label.toLowerCase(Locale.ROOT) + " that matches."
                : "Your Foundry user owns no " + type.get().label.toLowerCase(Locale.ROOT) + " that matches."));
            return;
        }
        String text = "### " + op.label + "\nChoose the " + type.get().label.toLowerCase(Locale.ROOT) + ".";
        if (choices.cut()) {
            text += "\nThe list shows the first " + choices.options().size() + " matches. Type a part of "
                + "the name in the form to find another one.";
        }
        sendSelect(as, text, StringSelectMenu.create(PICK + op.key)
            .setPlaceholder("Choose the document…")
            .addOptions(choices.options()).build());
    }

    /** The query of the document search. A player sees only the documents that the player owns. */
    static Map<String, String> searchQuery(DocType type, String filter, String foundryUserId, boolean gm) {
        Map<String, String> query = RelayQuery.forUser(foundryUserId, "filter", type.name);
        if (filter != null && !filter.isBlank()) query.put("query", filter.strip());
        query.put("excludeCompendiums", "true");
        query.put("minified", "true");
        query.put("limit", Integer.toString(SEARCH_LIMIT));
        if (!gm) query.put("ownedByUserId", foundryUserId);
        return query;
    }

    /** The documents that the select offers, and whether the list stops at the select limit. */
    record Choices(List<SelectOption> options, boolean cut) {}

    /** The world documents of the type in a search answer, at most one select of them. */
    static Choices documentChoices(JsonNode answer, DocType type, Op op) {
        List<SelectOption> out = new ArrayList<>();
        boolean cut = false;
        for (JsonNode row : RelayJson.collection(answer, "results")) {
            String uuid = RelayJson.text(row, "uuid");
            String name = RelayJson.text(row, "name");
            if (uuid == null || name == null) continue;
            if (DocType.ofUuid(uuid).filter(type::equals).isEmpty()) continue;
            if ((EDIT + op.key + ":" + uuid).length() > SelectMenu.ID_MAX_LENGTH) continue;
            if (out.size() == SelectMenu.OPTIONS_MAX_AMOUNT) {
                cut = true;
                break;
            }
            out.add(SelectOption.of(Picker.trim(name), uuid));
        }
        return new Choices(List.copyOf(out), cut);
    }

    /** Opens the form of the new value, or offers the users for Set ownership. */
    private void handlePick(BotSelectInteraction event, String opKey) {
        Optional<Op> op = Op.byKey(opKey);
        String uuid = event.getValues().isEmpty() ? null : event.getValues().get(0);
        Optional<DocType> type = DocType.ofUuid(uuid);
        if (op.isEmpty() || type.isEmpty() || !op.get().types().contains(type.get())) {
            event.deferEdit();
            event.getHook().sendEphemeral(EmbedFactory.error("Unknown document",
                "The bot does not know that document."));
            return;
        }
        switch (op.get()) {
            case RENAME -> event.openModal(Modal.create(EDIT + opKey + ":" + uuid, "Rename")
                .addComponents(Modals.field(NAME_FIELD, "New name", TextInputStyle.SHORT, true, MAX_NAME))
                .build());
            case IMAGE -> event.openModal(Modal.create(EDIT + opKey + ":" + uuid, "Set image")
                .addComponents(
                    Modals.field(URL_FIELD, "Image URL (or attach a file below)", TextInputStyle.SHORT,
                        false, MAX_URL),
                    Label.of("Image file", AttachmentUpload.create(FILE_FIELD)
                        .setRequiredRange(1, 1).setRequired(false).build()))
                .build());
            case OWNER -> offerUsers(event, uuid);
        }
    }

    // ------------------------------------------------------------- name, image

    /** Reads the new name or the new image, and writes it. */
    private void handleEdit(BotModalInteraction event, String rest) {
        BotInteraction as = SyntheticInteraction.from(event).ephemeral().build();
        Optional<GuildConfig> guildOpt = guildCtx.resolve(as);
        LocalModals.acknowledge(event);
        if (guildOpt.isEmpty()) return;
        GuildConfig guild = guildOpt.get();
        int colon = rest.indexOf(':');
        Optional<Op> op = colon < 0 ? Optional.empty() : Op.byKey(rest.substring(0, colon));
        String uuid = colon < 0 ? null : rest.substring(colon + 1);
        Optional<DocType> type = DocType.ofUuid(uuid);
        if (op.isEmpty() || op.get() == Op.OWNER || type.isEmpty() || !op.get().types().contains(type.get())) {
            as.getHook().sendEphemeral(EmbedFactory.error("Unknown document", "The bot does not know that document."));
            return;
        }
        Optional<String> user = links.require(guild, as);
        if (user.isEmpty()) return;
        Caller caller = new Caller(user.get(), guildCtx.isFoundryGm(as));

        Supplier<Map<String, Object>> data;
        if (op.get() == Op.RENAME) {
            String name = event.getValue(NAME_FIELD) == null ? "" : event.getValue(NAME_FIELD).strip();
            if (name.isEmpty()) {
                as.getHook().sendEphemeral(EmbedFactory.error("Rename", "Give the document a name."));
                return;
            }
            Map<String, Object> renamed = renameData(name);
            data = () -> renamed;
        } else {
            String url = event.getValue(URL_FIELD);
            List<AttachmentInput.Attachment> files = event.getAttachments(FILE_FIELD);
            data = () -> type.get().imageData(imageSource(url, files,
                file -> attachments.uploadToWorldFolder(guild, file, caller.foundryUserId())));
        }
        try {
            JsonNode answer = edit(uuid, caller,
                id -> relay.get(guild, "/get", RelayQuery.forUser(caller.foundryUserId(), "uuid", id)),
                data,
                (id, fields) -> update(guild, caller, id, fields));
            as.getHook().sendEphemeral(EmbedFactory.success(op.get().label, done(op.get(), answer)));
        } catch (CapabilityException e) {
            as.getHook().sendEphemeral(EmbedFactory.error(op.get().label, e.getMessage()));
        } catch (RuntimeException e) {
            as.getHook().sendEphemeral(EmbedFactory.error(op.get().label,
                RelayText.reasonOr(e, "The world did not accept the change.")));
        }
    }

    private JsonNode update(GuildConfig guild, Caller caller, String uuid, Map<String, Object> data) {
        return relay.put(guild, "/update", Map.of("data", data),
            RelayQuery.forUser(caller.foundryUserId(), "uuid", uuid));
    }

    static String done(Op op, JsonNode answer) {
        String name = documentName(answer);
        String which = name.isBlank() ? "The document" : "**" + name.replace("*", "") + "**";
        return switch (op) {
            case RENAME -> which + " has the new name.";
            case IMAGE -> which + " has the new image.";
            case OWNER -> "The ownership of " + (name.isBlank() ? "the document" : which) + " is changed.";
        };
    }

    /** The name of the document in an update answer, or an empty string. */
    static String documentName(JsonNode answer) {
        JsonNode entity = FoundryRelayClient.unwrap(answer);
        if (entity.isArray()) entity = entity.path(0);
        return entity.path("entity").isArray() ? entity.path("entity").path(0).path("name").asText("")
            : entity.path("name").asText("");
    }

    // -------------------------------------------------------------- ownership

    /** Offers the Foundry users that can get a level. A GM has full access, thus the list leaves the GMs out. */
    private void offerUsers(BotSelectInteraction event, String uuid) {
        BotInteraction as = SyntheticInteraction.from(event).ephemeral().build();
        Optional<GuildConfig> guildOpt = guildCtx.resolve(as);
        event.deferEdit();
        if (guildOpt.isEmpty() || !guildCtx.requireFoundryGm(as)) return;
        List<SelectOption> users = new ArrayList<>();
        try {
            for (JsonNode row : RelayJson.collection(relay.get(guildOpt.get(), "/users", Map.of()), "users")) {
                String id = RelayJson.text(row, "id", "_id");
                String name = RelayJson.text(row, "name");
                if (id == null || name == null || !FOUNDRY_ID.matcher(id).matches()) continue;
                if (row.path("isGM").asBoolean(false) || row.path("role").asInt(0) >= 3) continue;
                if (users.size() == SelectMenu.OPTIONS_MAX_AMOUNT) break;
                users.add(SelectOption.of(Picker.trim(name), id));
            }
        } catch (RuntimeException e) {
            event.getHook().sendEphemeral(EmbedFactory.error("Set ownership",
                RelayText.reasonOr(e, "The bot could not read the Foundry users.")));
            return;
        }
        if (users.isEmpty()) {
            event.getHook().sendEphemeral(EmbedFactory.error("Set ownership", "The world has no player user."));
            return;
        }
        editSelect(event, "### Set ownership\nChoose the Foundry user.",
            StringSelectMenu.create(USER_PICK + uuid).setPlaceholder("Choose the user…")
                .addOptions(users).build());
    }

    /** Offers the levels for the chosen user. */
    private void handleUserPick(BotSelectInteraction event, String uuid) {
        BotInteraction as = SyntheticInteraction.from(event).ephemeral().build();
        Optional<GuildConfig> guildOpt = guildCtx.resolve(as);
        event.deferEdit();
        if (guildOpt.isEmpty() || !guildCtx.requireFoundryGm(as)) return;
        String userId = event.getValues().isEmpty() ? null : event.getValues().get(0);
        if (DocType.ofUuid(uuid).isEmpty() || userId == null || !FOUNDRY_ID.matcher(userId).matches()) {
            event.getHook().sendEphemeral(EmbedFactory.error("Set ownership",
                "The bot does not know that document or user."));
            return;
        }
        StringSelectMenu.Builder levels = StringSelectMenu.create(LEVEL_PICK + uuid + ":" + userId)
            .setPlaceholder("Choose the level…");
        for (Level level : Level.values()) {
            levels.addOptions(SelectOption.of(level.label, Integer.toString(level.value)));
        }
        editSelect(event, "### Set ownership\nChoose the level of the user.", levels.build());
    }

    /** Writes the chosen level. */
    private void handleLevelPick(BotSelectInteraction event, String rest) {
        BotInteraction as = SyntheticInteraction.from(event).ephemeral().build();
        Optional<GuildConfig> guildOpt = guildCtx.resolve(as);
        event.deferEdit();
        if (guildOpt.isEmpty() || !guildCtx.requireFoundryGm(as)) return;
        GuildConfig guild = guildOpt.get();
        int colon = rest.lastIndexOf(':');
        String uuid = colon < 0 ? null : rest.substring(0, colon);
        String userId = colon < 0 ? null : rest.substring(colon + 1);
        Optional<Level> level = Level.byValue(event.getValues().isEmpty() ? null : event.getValues().get(0));
        if (DocType.ofUuid(uuid).isEmpty() || !FOUNDRY_ID.matcher(userId == null ? "" : userId).matches()
                || level.isEmpty()) {
            event.getHook().sendEphemeral(EmbedFactory.error("Set ownership",
                "The bot does not know that document or user."));
            return;
        }
        Optional<String> gmUser = links.require(guild, as);
        if (gmUser.isEmpty()) return;
        Caller caller = new Caller(gmUser.get(), true);
        Map<String, Object> data = ownershipData(userId, level.get());
        try {
            JsonNode answer = edit(uuid, caller, id -> null, () -> data, (id, fields) -> update(guild, caller, id, fields));
            event.getHook().editComponents(ComponentView.of(Container.of(List.<ContainerChildComponent>of(
                TextDisplay.of("### Set ownership\n" + done(Op.OWNER, answer) + " The user has the level **"
                    + level.get().label + "**.")))
                .withAccentColor(EmbedFactory.COLOR_SUCCESS))).queue();
        } catch (RuntimeException e) {
            event.getHook().sendEphemeral(EmbedFactory.error("Set ownership",
                RelayText.reasonOr(e, "The world did not accept the change.")));
        }
    }

    // ------------------------------------------------------------------- core

    /** The Foundry user who asks for the edit, and whether that user is a GM. */
    record Caller(String foundryUserId, boolean gm) {}

    /** The {@code GET /get} call of one document. */
    @FunctionalInterface
    interface Read {
        JsonNode get(String uuid);
    }

    /** The {@code PUT /update} call with its {@code data} object. */
    @FunctionalInterface
    interface Write {
        JsonNode update(String uuid, Map<String, Object> data);
    }

    /**
     * Checks the caller, builds the {@code data} object and writes it.
     *
     * <p>A player must own the document. The bot reads it first and refuses before any upload
     * and any write. An exception from the data supplier, such as a refused upload, stops the
     * method before the write.
     */
    static JsonNode edit(String uuid, Caller caller, Read read, Supplier<Map<String, Object>> data, Write write) {
        if (!caller.gm()) {
            requireOwner(uuid, caller.foundryUserId(), read);
        }
        Map<String, Object> fields = data.get();
        if (fields.size() != 1) {
            throw new IllegalStateException("A quick edit writes one field, not " + fields.keySet() + ".");
        }
        return write.update(uuid, fields);
    }

    /** Refuses a caller whose Foundry user does not own the document. */
    static void requireOwner(String uuid, String foundryUserId, Read read) {
        JsonNode answer;
        try {
            answer = read.get(uuid);
        } catch (RuntimeException e) {
            throw new CapabilityException(CapabilityException.Kind.PERMISSION,
                "The bot could not confirm that your Foundry user owns this document. Only the owner "
                    + "or a GM can change it.", e);
        }
        if (!owns(answer, foundryUserId)) {
            throw new CapabilityException(CapabilityException.Kind.PERMISSION,
                "Your Foundry user does not own this document. Only the owner or a GM can change it.");
        }
    }

    /**
     * True when the user has the Owner level on the document.
     *
     * <p>Foundry reads the entry of the user first, and the {@code default} entry when the user
     * has none.
     */
    static boolean owns(JsonNode answer, String foundryUserId) {
        if (answer == null || foundryUserId == null) return false;
        JsonNode entity = FoundryRelayClient.unwrap(answer);
        if (entity.isArray()) entity = entity.path(0);
        JsonNode ownership = entity.path("ownership");
        JsonNode level = ownership.has(foundryUserId) ? ownership.get(foundryUserId) : ownership.path("default");
        return level.isNumber() && level.asInt() >= Level.OWNER.value;
    }

    static Map<String, Object> renameData(String name) {
        String trimmed = name.strip();
        return Map.of("name", trimmed.length() > MAX_NAME ? trimmed.substring(0, MAX_NAME) : trimmed);
    }

    static Map<String, Object> ownershipData(String foundryUserId, Level level) {
        return Map.of("ownership", Map.of(foundryUserId, level.value));
    }

    /** The upload of one attached file. */
    @FunctionalInterface
    interface Upload {
        JsonNode send(AttachmentInput.Attachment file);
    }

    /**
     * The image path: the URL that the form got, or the path of the uploaded file.
     *
     * @throws CapabilityException when the form got both or neither, when the URL is not an
     *         http or https URL, or when the upload fails
     */
    static String imageSource(String url, List<AttachmentInput.Attachment> files, Upload upload) {
        boolean hasUrl = url != null && !url.isBlank();
        boolean hasFile = files != null && !files.isEmpty();
        if (hasUrl == hasFile) {
            throw new CapabilityException(CapabilityException.Kind.BAD_VALUE,
                "Give an image URL or attach an image file. Give one of the two, not both.");
        }
        if (hasUrl) {
            return checkedUrl(url.strip());
        }
        return AttachmentInput.imagePath(upload.send(files.get(0)));
    }

    private static String checkedUrl(String url) {
        try {
            URI uri = new URI(url);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if ((scheme.equals("http") || scheme.equals("https")) && uri.getHost() != null) {
                return url;
            }
        } catch (URISyntaxException ignored) {
            // The message below covers it.
        }
        throw new CapabilityException(CapabilityException.Kind.BAD_VALUE,
            "The image URL must start with `https://` or `http://`.");
    }

    // ---------------------------------------------------------------- replies

    private static void sendSelect(BotInteraction event, String text, StringSelectMenu menu) {
        event.getHook().sendComponents(ComponentView.of(Container.of(List.<ContainerChildComponent>of(
            TextDisplay.of(text), ActionRow.of(menu)))
            .withAccentColor(EmbedFactory.COLOR_NORMAL))).setEphemeral(true).queue();
    }

    private static void editSelect(BotSelectInteraction event, String text, StringSelectMenu menu) {
        event.getHook().editComponents(ComponentView.of(Container.of(List.<ContainerChildComponent>of(
            TextDisplay.of(text), ActionRow.of(menu)))
            .withAccentColor(EmbedFactory.COLOR_NORMAL))).queue();
    }
}
