package io.github.threehats.portal.interaction;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.threehats.portal.capability.CapabilityException;
import io.github.threehats.portal.config.BotConfig;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryMediaClient;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.relay.RelayStatusCache;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import okhttp3.HttpUrl;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.jboss.logging.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Takes a file that a Discord user attached and uploads it to the Foundry data folder.
 *
 * <p>The rules:
 * <ul>
 *   <li>The file must come from the Discord CDN. Any other host is refused.</li>
 *   <li>The file must be an image, or a WebM or MP4 video for an animated map. SVG is refused,
 *       because an SVG can hold a script that runs on the Foundry origin.</li>
 *   <li>The limit is the smallest of {@code BOT_UPLOAD_MAX_MB}, {@code maxUploadSizeMB} of
 *       the relay and, when the relay gives it, {@code maxUploadSizeMB} of the world. The bot
 *       counts the bytes as they arrive and stops at the limit. It does not trust the size
 *       that Discord declares.</li>
 *   <li>The file goes to a temp file and then to the relay as a stream. The heap never holds
 *       the whole file, and the temp file is deleted after the call.</li>
 *   <li>One upload runs for each guild, and two for the bot, so temp files cannot fill the
 *       disk.</li>
 *   <li>The upload runs as the linked Foundry user. Foundry gives the "Upload Files"
 *       permission to the Assistant GM role and up by default.</li>
 * </ul>
 */
@ApplicationScoped
public class AttachmentInput {

    private static final Logger log = Logger.getLogger(AttachmentInput.class);

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** The hosts that serve Discord attachments. */
    public static final Set<String> CDN_HOSTS = Set.of("cdn.discordapp.com", "media.discordapp.net");

    /** The MIME types that the bot uploads, with the file extension of each. */
    static final Map<String, String> TYPES = Map.of(
            "image/png", "png",
            "image/jpeg", "jpg",
            "image/gif", "gif",
            "image/webp", "webp",
            "image/avif", "avif",
            "video/webm", "webm",
            "video/mp4", "mp4");

    /** How many uploads the bot runs at the same time, for all guilds together. */
    static final int BOT_SLOTS = 2;

    /** The module text when the linked user does not have the "Upload Files" permission. */
    static final String PERMISSION_TEXT = "FILES_UPLOAD";

    /** The relay text with a 413 when the module of the world is older than 4.0.0. */
    static final String OLD_MODULE_TEXT = "update the module";

    private static final int CHUNK_BYTES = 64 * 1024;

    private static final long MB = 1L << 20;

    @Inject
    BotConfig config;

    @Inject
    FoundryRelayClient relay;

    @Inject
    FoundryMediaClient media;

    @Inject
    FoundryCoreClient core;

    @Inject
    RelayStatusCache status;

    /** Reads from the Discord CDN. It follows no redirect, thus it cannot leave the CDN. */
    OkHttpClient cdn;

    final Semaphore slots = new Semaphore(BOT_SLOTS);

    private final Set<String> busyGuilds = ConcurrentHashMap.newKeySet();

    /**
     * One file from a modal file field.
     *
     * @param url         the CDN address
     * @param filename    the name that the user gave the file
     * @param contentType the MIME type that Discord gives, or null
     * @param size        the size that Discord declares, in bytes
     */
    public record Attachment(String url, String filename, String contentType, long size) {

        /** The text that the menu state holds for this file. */
        public String toJson() {
            ObjectNode node = MAPPER.createObjectNode();
            node.put("url", url);
            node.put("filename", filename);
            node.put("contentType", contentType);
            node.put("size", size);
            return node.toString();
        }

        /**
         * Reads the text of {@link #toJson}.
         *
         * @return null when the text is not a file from a form
         */
        public static Attachment fromJson(String text) {
            if (text == null || text.isBlank()) return null;
            try {
                JsonNode node = MAPPER.readTree(text);
                if (node == null || !node.path("url").isTextual()) return null;
                return new Attachment(node.path("url").asText(), node.path("filename").asText(""),
                        node.path("contentType").isTextual() ? node.path("contentType").asText() : null,
                        node.path("size").asLong(0));
            } catch (JsonProcessingException e) {
                return null;
            }
        }
    }

    /**
     * The world of the guild client, from {@code GET /clients}.
     *
     * @param id              the Foundry world id, or the client id when the relay does not give it
     * @param maxUploadSizeMB the upload limit of the world, when the relay gives it
     */
    record World(String id, OptionalInt maxUploadSizeMB) {
    }

    public AttachmentInput() {
    }

    @PostConstruct
    void init() {
        cdn = relay.getHttpClient().newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .build();
    }

    /** The path of the uploaded file, from the answer of {@code POST /upload}, or null. */
    public static String uploadedPath(JsonNode answer) {
        if (answer == null) return null;
        for (JsonNode node : List.of(answer, FoundryRelayClient.unwrap(answer))) {
            JsonNode path = node.path("path");
            if (path.isTextual() && !path.asText().isBlank()) return path.asText();
        }
        return null;
    }

    /**
     * The path of an uploaded image, from the answer of {@code POST /upload}.
     *
     * @throws CapabilityException when the answer holds no path
     */
    public static String imagePath(JsonNode answer) {
        String path = uploadedPath(answer);
        if (path == null) {
            throw new CapabilityException(CapabilityException.Kind.RELAY_ERROR,
                    "The relay did not give the path of the uploaded image. The bot changed nothing.");
        }
        return path;
    }

    /**
     * Uploads a file to the upload folder of the world: {@code BOT_UPLOAD_FOLDER/<world id>}.
     *
     * @param userId the Foundry user id of the verified link. The upload runs as that user.
     * @return the relay answer
     * @throws CapabilityException with a message for the user
     * @throws RelayException for a relay failure that has no upload message of its own
     */
    public JsonNode uploadToWorldFolder(GuildConfig guild, Attachment file, String userId) {
        return upload(guild, file, this::worldFolder, userId, temp -> { });
    }

    /**
     * Uploads a file to the upload folder of the world, and lets the caller read the file first.
     *
     * @param inspect reads the downloaded file before the upload. An exception from it stops
     *                the upload, and the exception goes to the caller.
     * @return the relay answer
     * @throws CapabilityException with a message for the user
     * @throws RelayException for a relay failure that has no upload message of its own
     */
    public JsonNode uploadToWorldFolder(GuildConfig guild, Attachment file, String userId, Consumer<Path> inspect) {
        return upload(guild, file, this::worldFolder, userId, inspect);
    }

    /**
     * Uploads a file to a folder of the Foundry data folder, with a safe file name.
     *
     * @return the relay answer
     * @throws CapabilityException with a message for the user
     * @throws RelayException for a relay failure that has no upload message of its own
     */
    public JsonNode upload(GuildConfig guild, Attachment file, String folder, String userId) {
        return upload(guild, file, world -> folder, userId, temp -> { });
    }

    private JsonNode upload(GuildConfig guild, Attachment file, Function<World, String> folder, String userId,
                            Consumer<Path> inspect) {
        String mimeType = check(file);
        if (!slots.tryAcquire()) {
            throw new CapabilityException(CapabilityException.Kind.RATE_LIMITED,
                    "The bot uploads other files now. Try again in a minute.");
        }
        try {
            if (!busyGuilds.add(guild.guildId)) {
                throw new CapabilityException(CapabilityException.Kind.RATE_LIMITED,
                        "An upload for this server runs now. Wait until it ends, then try again.");
            }
            try {
                return send(guild, file, mimeType, folder, userId, inspect);
            } finally {
                busyGuilds.remove(guild.guildId);
            }
        } finally {
            slots.release();
        }
    }

    private JsonNode send(GuildConfig guild, Attachment file, String mimeType, Function<World, String> folderOf,
                          String userId, Consumer<Path> inspect) {
        World world = world(guild);
        int capMb = capMb(guild, world);
        long capBytes = capMb * MB;
        if (file.size() > capBytes) {
            throw tooLarge(file, capMb);
        }
        Path temp = download(file, capMb);
        try {
            inspect.accept(temp);
            long bytes = Files.size(temp);
            String name = safeFileName(file.filename(), mimeType, Long.toString(System.currentTimeMillis(), 36));
            return media.upload(guild, temp, mimeType, folderOf.apply(world), name, bytes, userId);
        } catch (IOException e) {
            throw new CapabilityException(CapabilityException.Kind.RELAY_ERROR,
                    "The bot could not read the file that it downloaded. Try again.", e);
        } catch (RelayException e) {
            throw uploadFailure(e, guild);
        } finally {
            delete(temp);
        }
    }

    // ---------------------------------------------------------------- checks

    /**
     * Refuses a file that does not come from the Discord CDN or that is not an image or a video.
     * When Discord gives no MIME type, the file extension gives it.
     *
     * @return the MIME type, without parameters
     */
    static String check(Attachment file) {
        if (file == null) {
            throw new CapabilityException(CapabilityException.Kind.MISSING_VALUE,
                    "No file arrived. Attach a file in the form, then try again.");
        }
        HttpUrl url = HttpUrl.parse(file.url() == null ? "" : file.url());
        if (url == null || !url.isHttps() || !CDN_HOSTS.contains(url.host())) {
            throw new CapabilityException(CapabilityException.Kind.BAD_VALUE,
                    "The bot uploads only files that are attached in Discord.");
        }
        String type = file.contentType() == null || file.contentType().isBlank()
                ? typeOfName(file.filename())
                : file.contentType().split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        if (!TYPES.containsKey(type)) {
            throw new CapabilityException(CapabilityException.Kind.BAD_VALUE,
                    "The bot uploads PNG, JPEG, GIF, WebP and AVIF images, and WebM and MP4 videos. "
                            + "Attach a file of one of these types.");
        }
        return type;
    }

    private static String typeOfName(String filename) {
        String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        if (dot < 0) return "";
        String extension = name.substring(dot + 1);
        if (extension.equals("jpeg")) return "image/jpeg";
        for (Map.Entry<String, String> entry : TYPES.entrySet()) {
            if (entry.getValue().equals(extension)) return entry.getKey();
        }
        return "";
    }

    /**
     * The upload limit in MB: the smallest of the bot setting, the relay limit and the world limit.
     *
     * @throws CapabilityException when the relay gives no limit, which is a relay before 4.0.0
     */
    int capMb(GuildConfig guild, World world) {
        OptionalInt relayLimit;
        try {
            relayLimit = status.maxUploadSizeMB(guild.relayUrl);
        } catch (RelayException e) {
            throw new CapabilityException(CapabilityException.Kind.UNREACHABLE,
                    "The bot could not read the upload limit of the relay. Check that the relay runs, "
                            + "then try again.", e);
        }
        if (relayLimit.isEmpty()) {
            throw new CapabilityException(CapabilityException.Kind.UNSUPPORTED,
                    "The relay of this server does not take uploads from the bot. The relay must be "
                            + "version 4.0.0 or later.");
        }
        int cap = Math.min(config.uploadMaxMb(), relayLimit.getAsInt());
        return world.maxUploadSizeMB().isPresent() ? Math.min(cap, world.maxUploadSizeMB().getAsInt()) : cap;
    }

    /**
     * Copies the file from the CDN to a temp file and stops at the limit.
     *
     * @return the temp file. The caller deletes it.
     */
    Path download(Attachment file, int capMb) {
        long capBytes = capMb * MB;
        Path temp;
        try {
            temp = Files.createTempFile("discord-upload-", ".part");
        } catch (IOException e) {
            throw new CapabilityException(CapabilityException.Kind.RELAY_ERROR,
                    "The bot could not make a temp file for the upload. Tell the bot operator.", e);
        }
        boolean kept = false;
        Request request = new Request.Builder().url(file.url()).get().build();
        Call call = cdn.newCall(request);
        // The read timeout of the client is for one read. A slow sender that never stops
        // would hold one of the upload slots of all guilds with no end.
        call.timeout().timeout(downloadTimeout(file.size()).toMillis(), TimeUnit.MILLISECONDS);
        try (Response response = call.execute()) {
            if (!response.isSuccessful()) {
                throw new CapabilityException(CapabilityException.Kind.NOT_FOUND,
                        "Discord did not give the file (status " + response.code() + "). Attach it again.");
            }
            long total = 0;
            byte[] chunk = new byte[CHUNK_BYTES];
            try (InputStream in = response.body().byteStream(); OutputStream out = Files.newOutputStream(temp)) {
                int read;
                while ((read = in.read(chunk)) != -1) {
                    total += read;
                    if (total > capBytes) {
                        throw tooLarge(file, capMb);
                    }
                    out.write(chunk, 0, read);
                }
            }
            kept = true;
            return temp;
        } catch (IOException e) {
            throw new CapabilityException(CapabilityException.Kind.UNREACHABLE,
                    "The bot could not download the file from Discord. Try again.", e);
        } finally {
            if (!kept) delete(temp);
        }
    }

    /**
     * The time a download can take, from the connect to the last byte: 30 seconds plus 4
     * seconds for each MB that Discord declares. That is a line of 2 Mbit each second, which
     * a bot on a home line can have. The top is 14 minutes, because Discord takes the answer
     * of an interaction for 15 minutes.
     */
    static Duration downloadTimeout(long bytes) {
        long mb = (Math.max(0, bytes) + MB - 1) / MB;
        return Duration.ofSeconds(Math.min(30 + 4 * mb, MAX_DOWNLOAD_SECONDS));
    }

    private static final long MAX_DOWNLOAD_SECONDS = 840;

    private static CapabilityException tooLarge(Attachment file, int capMb) {
        return new CapabilityException(CapabilityException.Kind.BAD_VALUE,
                "**" + displayName(file) + "** is larger than the upload limit of " + capMb + " MB.");
    }

    private static String displayName(Attachment file) {
        String name = file.filename() == null || file.filename().isBlank() ? "The file" : file.filename();
        return name.replace("*", "").replace("`", "");
    }

    /**
     * Gives a relay refusal its upload message, or gives the failure back unchanged.
     *
     * <p>A 413 means that the limit can have changed, thus the bot reads the relay status
     * again before the next upload.
     */
    RuntimeException uploadFailure(RelayException failure, GuildConfig guild) {
        int code = failure.getHttpStatus();
        String text = failure.getMessage() == null ? "" : failure.getMessage();
        if (text.contains(PERMISSION_TEXT)) {
            return new CapabilityException(CapabilityException.Kind.PERMISSION,
                    "Your Foundry user does not have the \"Upload Files\" permission. Ask the GM to give "
                            + "you that permission, or give an image URL in place of a file.", failure);
        }
        if (code == 413) {
            status.forget(guild.relayUrl);
            if (failure.isRelayText() && text.toLowerCase(Locale.ROOT).contains(OLD_MODULE_TEXT)) {
                return new CapabilityException(CapabilityException.Kind.UNSUPPORTED,
                        "The Foundry module of this world takes uploads of at most 250 MB. The GM must "
                                + "update the Foundry module to version 4.0.0 or later.", failure);
            }
            return new CapabilityException(CapabilityException.Kind.BAD_VALUE,
                    "The relay refused the file because it is larger than the relay upload limit. The "
                            + "relay operator sets this limit with `MAX_UPLOAD_SIZE_MB`.", failure);
        }
        if (code == 408 || code == 504) {
            return new CapabilityException(CapabilityException.Kind.RELAY_ERROR,
                    "The upload took too long. The file is too large for this connection to Foundry. "
                            + "Try a smaller file.", failure);
        }
        return failure;
    }

    // ----------------------------------------------------------------- names

    /** The folder of the world: the setting, then the world id. */
    String worldFolder(World world) {
        String base = config.uploadFolder() == null ? "" : config.uploadFolder().trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        while (base.startsWith("/")) base = base.substring(1);
        String id = safeName(world.id());
        return base.isEmpty() ? id : base + "/" + id;
    }

    /** The world of the guild client. The relay gives the world id and limit only when it knows them. */
    World world(GuildConfig guild) {
        try {
            JsonNode clients = core.getClients(guild);
            if (clients.isArray()) {
                for (JsonNode client : clients) {
                    String id = client.path("clientId").asText(client.path("id").asText(""));
                    if (!id.equals(guild.clientId)) continue;
                    String world = client.path("worldId").asText("");
                    JsonNode limit = client.path("maxUploadSizeMB");
                    return new World(world.isBlank() ? guild.clientId : world,
                            limit.canConvertToInt() && limit.asInt() > 0
                                    ? OptionalInt.of(limit.asInt()) : OptionalInt.empty());
                }
            }
        } catch (RelayException e) {
            log.debugf("No world for guild %s: %s", guild.guildId, e.getMessage());
        }
        return new World(guild.clientId, OptionalInt.empty());
    }

    /**
     * A file name that Foundry and every file system accept.
     *
     * <p>The name keeps letters, digits, {@code -} and {@code _} of the original name, then the
     * suffix, then the extension of the MIME type. The suffix keeps two uploads of the same
     * name apart, because the upload never replaces a file.
     */
    static String safeFileName(String original, String mimeType, String suffix) {
        String base = original == null ? "" : original;
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        return safeName(base) + "-" + suffix + "." + TYPES.get(mimeType);
    }

    private static String safeName(String text) {
        String clean = (text == null ? "" : text).replaceAll("[^A-Za-z0-9_-]+", "-")
                .replaceAll("-{2,}", "-")
                .replaceAll("^-+|-+$", "");
        if (clean.length() > 60) clean = clean.substring(0, 60);
        return clean.isEmpty() ? "file" : clean;
    }

    private static void delete(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            log.warnf("Could not delete the upload temp file %s: %s", file, e.getMessage());
        }
    }
}
