package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.capability.CapabilityException;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.format.RelayText;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.AttachmentInput;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.BotModalInteraction;
import io.github.threehats.portal.interaction.SyntheticInteraction;
import io.github.threehats.portal.menu.LocalAction;
import io.github.threehats.portal.menu.LocalModals;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.menu.feed.RelayQuery;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.components.attachmentupload.AttachmentUpload;
import net.dv8tion.jda.api.components.label.Label;
import net.dv8tion.jda.api.components.textinput.TextInputStyle;
import net.dv8tion.jda.api.modals.Modal;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Scene from map, the GM control of {@code /world} that makes a scene from an attached image.
 *
 * <p>One form takes the image, the scene name and the grid size. The bot reads the width and
 * the height from the image header, uploads the image to the upload folder of the world, and
 * then creates the scene with {@code POST /scene}. The {@code data} object always holds the
 * same five fields: {@code name}, {@code background.src}, {@code grid.size}, {@code width} and
 * {@code height}. Thus {@code post_scene} stays out of the generic menu.
 *
 * <p>A failed upload stops the control before the create, thus a scene never points to a file
 * that is not there.
 */
@ApplicationScoped
public class SceneFromMap implements HubNavigation.HubLocal {

    /** The first part of every id that this class owns. */
    public static final String PREFIX = "world:mapscene";

    static final String CREATE = PREFIX;

    static final String FILE_FIELD = "map";
    static final String NAME_FIELD = "name";
    static final String GRID_FIELD = "grid";

    static final int DEFAULT_GRID = 100;
    static final int MIN_GRID = 50;
    static final int MAX_GRID = 500;
    static final int MAX_NAME = 100;

    /** The longest side of a map, in pixels. A damaged header can give a size that no scene can have. */
    static final int MAX_SIDE = 16384;

    /** The part of the file that the header reader reads. A JPEG can put its size after large metadata. */
    static final int HEAD_BYTES = 1 << 20;

    static final LocalAction ACTION = new LocalAction(CREATE, MenuHub.WORLD, "Scenes", "Scene from map",
        AccessLevel.GM, "Makes a scene from an attached map image.", null, "scene:write", List.of("file:write"));

    public static final List<LocalAction> ACTIONS = List.of(ACTION);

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

    /** Opens the form of the map. */
    @Override
    public boolean runLocal(BotInteraction event, String actionId) {
        if (!CREATE.equals(actionId)) {
            return false;
        }
        // The menu shows the row to a GM alone. That is not the boundary: an id comes back
        // from the client, and a user can replay one.
        if (!guildCtx.requireFoundryGm(event, "Scene from map")) {
            return true;
        }
        Modal modal = Modal.create(LocalModals.id(CREATE, event), "Scene from map")
            .addComponents(
                Label.of("Map image", AttachmentUpload.create(FILE_FIELD).setRequiredRange(1, 1).build()),
                Modals.field(NAME_FIELD, "Scene name", TextInputStyle.SHORT, true, MAX_NAME),
                Modals.field(GRID_FIELD, "Grid size in pixels (" + DEFAULT_GRID + " if empty)",
                    TextInputStyle.SHORT, false, 3))
            .build();
        LocalModals.askOrButton(event, "Scene from map", modal, CREATE);
        return true;
    }

    // ------------------------------------------------------------------- form

    /** Reads the form, uploads the map and creates the scene. */
    public void handleModal(BotModalInteraction event) {
        if (!CREATE.equals(LocalModals.actionId(event.getModalId()))) {
            return;
        }
        BotInteraction as = SyntheticInteraction.from(event).ephemeral().build();
        Optional<GuildConfig> guildOpt = guildCtx.resolve(as);
        LocalModals.acknowledge(event);
        if (guildOpt.isEmpty() || !guildCtx.requireFoundryGm(as)) {
            return;
        }
        GuildConfig guild = guildOpt.get();

        List<AttachmentInput.Attachment> files = event.getAttachments(FILE_FIELD);
        Form form = Form.parse(event.getValue(NAME_FIELD), event.getValue(GRID_FIELD));
        if (form.error() != null) {
            as.getHook().sendEphemeral(EmbedFactory.error("Scene from map", form.error()));
            return;
        }
        if (files.isEmpty()) {
            as.getHook().sendEphemeral(EmbedFactory.error("Scene from map",
                "No file arrived. Attach a map image in the form, then try again."));
            return;
        }
        String userId = links.findCaller(guild, as).orElse(null);
        try {
            JsonNode scene = create(form,
                inspect -> attachments.uploadToWorldFolder(guild, files.get(0), userId, inspect),
                data -> relay.post(guild, "/scene", Map.of("data", data), RelayQuery.forUser(userId)));
            as.getHook().sendEphemeral(EmbedFactory.success("Scene from map", created(form, scene)));
        } catch (CapabilityException e) {
            as.getHook().sendEphemeral(EmbedFactory.error("Scene from map", e.getMessage()));
        } catch (RuntimeException e) {
            as.getHook().sendEphemeral(EmbedFactory.error("Scene from map",
                RelayText.reasonOr(e, "The world did not create the scene.")));
        }
    }

    static String created(Form form, JsonNode scene) {
        JsonNode data = FoundryRelayClient.unwrap(scene);
        String name = data.path("name").asText(form.name());
        return "The world has the new scene **" + name.replace("*", "") + "**. Open it in Foundry to "
            + "place the tokens and the walls.";
    }

    // ------------------------------------------------------------------- core

    /** The name and the grid size of the form, or the reason that the form is not valid. */
    record Form(String name, int grid, String error) {

        static Form parse(String name, String grid) {
            String trimmed = name == null ? "" : name.strip();
            if (trimmed.isEmpty()) {
                return new Form("", 0, "Give the scene a name.");
            }
            if (trimmed.length() > MAX_NAME) {
                trimmed = trimmed.substring(0, MAX_NAME);
            }
            if (grid == null || grid.isBlank()) {
                return new Form(trimmed, DEFAULT_GRID, null);
            }
            int size;
            try {
                size = Integer.parseInt(grid.strip());
            } catch (NumberFormatException e) {
                return new Form(trimmed, 0, "The grid size needs a whole number. "
                    + Texts.gave(grid.strip()));
            }
            if (size < MIN_GRID || size > MAX_GRID) {
                return new Form(trimmed, 0, "The grid size must be from " + MIN_GRID + " to " + MAX_GRID
                    + " pixels.");
            }
            return new Form(trimmed, size, null);
        }
    }

    /** The width and the height of an image, in pixels. */
    record ImageSize(int width, int height) {}

    /** The upload. It gives the downloaded file to the inspector before it sends the file. */
    @FunctionalInterface
    interface Upload {
        JsonNode send(Consumer<Path> inspect);
    }

    /** The {@code POST /scene} call with its {@code data} object. */
    @FunctionalInterface
    interface CreateScene {
        JsonNode send(Map<String, Object> data);
    }

    /**
     * Uploads the map and then creates the scene.
     *
     * <p>The size comes from the downloaded file, before the upload. An image that the bot
     * cannot measure therefore never reaches Foundry. An exception from the upload stops the
     * method before the create.
     */
    static JsonNode create(Form form, Upload upload, CreateScene createScene) {
        ImageSize[] size = new ImageSize[1];
        JsonNode answer = upload.send(file -> size[0] = readSize(file));
        String src = AttachmentInput.uploadedPath(answer);
        if (src == null || size[0] == null) {
            throw new CapabilityException(CapabilityException.Kind.RELAY_ERROR,
                "The relay did not give the path of the uploaded map. The bot made no scene.");
        }
        return createScene.send(sceneData(form, src, size[0]));
    }

    /** The {@code data} object of the new scene. */
    static Map<String, Object> sceneData(Form form, String src, ImageSize size) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("name", form.name());
        data.put("background", Map.of("src", src));
        data.put("grid", Map.of("size", form.grid()));
        data.put("width", size.width());
        data.put("height", size.height());
        return data;
    }

    // ----------------------------------------------------------------- header

    private static ImageSize readSize(Path file) {
        byte[] head;
        try (InputStream in = Files.newInputStream(file)) {
            head = in.readNBytes(HEAD_BYTES);
        } catch (IOException e) {
            throw new CapabilityException(CapabilityException.Kind.RELAY_ERROR,
                "The bot could not read the map that it downloaded. Try again.", e);
        }
        ImageSize size = imageSize(head);
        if (size == null || size.width() <= 0 || size.height() <= 0) {
            throw new CapabilityException(CapabilityException.Kind.BAD_VALUE,
                "The bot could not read the size of the map. Attach a PNG, JPEG, GIF, WebP or AVIF image.");
        }
        if (size.width() > MAX_SIDE || size.height() > MAX_SIDE) {
            throw new CapabilityException(CapabilityException.Kind.BAD_VALUE,
                "The header of the map gives " + size.width() + " by " + size.height() + " pixels. "
                    + "A side can have " + MAX_SIDE + " pixels at most.");
        }
        return size;
    }

    /**
     * The size in the header of a PNG, GIF, JPEG, WebP or AVIF image.
     *
     * @return null when the bytes are not one of these formats or the header is cut
     */
    static ImageSize imageSize(byte[] b) {
        if (b == null || b.length < 12) return null;
        try {
            if (starts(b, 0, new byte[] {(byte) 0x89, 'P', 'N', 'G'})) {
                return new ImageSize(be32(b, 16), be32(b, 20));
            }
            if (starts(b, 0, "GIF8".getBytes(StandardCharsets.US_ASCII))) {
                return new ImageSize(le16(b, 6), le16(b, 8));
            }
            if ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8) {
                return jpegSize(b);
            }
            if (starts(b, 0, ascii("RIFF")) && starts(b, 8, ascii("WEBP"))) {
                return webpSize(b);
            }
            if (starts(b, 4, ascii("ftyp"))) {
                return avifSize(b);
            }
        } catch (ArrayIndexOutOfBoundsException e) {
            return null;
        }
        return null;
    }

    private static ImageSize jpegSize(byte[] b) {
        int i = 2;
        while (i + 9 < b.length) {
            if ((b[i] & 0xFF) != 0xFF) return null;
            int marker = b[i + 1] & 0xFF;
            if (marker == 0xFF) {
                i++;
                continue;
            }
            if (marker == 0x01 || (marker >= 0xD0 && marker <= 0xD9)) {
                i += 2;
                continue;
            }
            boolean frame = marker >= 0xC0 && marker <= 0xCF
                && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
            if (frame) {
                return new ImageSize(be16(b, i + 7), be16(b, i + 5));
            }
            i += 2 + be16(b, i + 2);
        }
        return null;
    }

    private static ImageSize webpSize(byte[] b) {
        if (starts(b, 12, ascii("VP8X"))) {
            return new ImageSize(1 + le24(b, 24), 1 + le24(b, 27));
        }
        if (starts(b, 12, ascii("VP8L"))) {
            int b1 = b[21] & 0xFF, b2 = b[22] & 0xFF, b3 = b[23] & 0xFF, b4 = b[24] & 0xFF;
            return new ImageSize(1 + (((b2 & 0x3F) << 8) | b1),
                1 + (((b4 & 0x0F) << 10) | (b3 << 2) | ((b2 & 0xC0) >> 6)));
        }
        if (starts(b, 12, ascii("VP8 "))) {
            return new ImageSize(le16(b, 26) & 0x3FFF, le16(b, 28) & 0x3FFF);
        }
        return null;
    }

    /** The largest {@code ispe} box of an AVIF file. A smaller box is a thumbnail or an alpha plane. */
    private static ImageSize avifSize(byte[] b) {
        ImageSize best = null;
        byte[] ispe = ascii("ispe");
        for (int i = 4; i + 16 <= b.length; i++) {
            if (!starts(b, i, ispe)) continue;
            ImageSize size = new ImageSize(be32(b, i + 8), be32(b, i + 12));
            if (best == null || (long) size.width() * size.height() > (long) best.width() * best.height()) {
                best = size;
            }
        }
        return best;
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    private static boolean starts(byte[] b, int at, byte[] prefix) {
        if (at + prefix.length > b.length) return false;
        for (int i = 0; i < prefix.length; i++) {
            if (b[at + i] != prefix[i]) return false;
        }
        return true;
    }

    private static int be16(byte[] b, int at) {
        return ((b[at] & 0xFF) << 8) | (b[at + 1] & 0xFF);
    }

    private static int be32(byte[] b, int at) {
        return ((b[at] & 0xFF) << 24) | ((b[at + 1] & 0xFF) << 16) | ((b[at + 2] & 0xFF) << 8) | (b[at + 3] & 0xFF);
    }

    private static int le16(byte[] b, int at) {
        return (b[at] & 0xFF) | ((b[at + 1] & 0xFF) << 8);
    }

    private static int le24(byte[] b, int at) {
        return (b[at] & 0xFF) | ((b[at + 1] & 0xFF) << 8) | ((b[at + 2] & 0xFF) << 16);
    }
}
