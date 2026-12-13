package io.github.threehats.portal.interaction;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.CapabilityException;
import io.github.threehats.portal.config.BotConfig;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryMediaClient;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.relay.RelayStatusCache;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The checks, the limit and the messages of an upload from a Discord attachment. */
class AttachmentInputTest {

    private static final String RELAY = "https://relay.example";
    private static final String CDN_URL = "https://cdn.discordapp.com/attachments/1/2/map.png";
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final long MB = 1L << 20;

    private AttachmentInput input;
    private BotConfig config;
    private RelayStatusCache status;
    private FoundryMediaClient media;
    private FoundryCoreClient core;
    private GuildConfig guild;

    /** The bytes that the fake CDN serves. */
    private byte[] served = new byte[1000];

    /** The temp files that reached the upload call. */
    private final List<Path> uploaded = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        config = mock(BotConfig.class);
        when(config.uploadMaxMb()).thenReturn(500);
        when(config.uploadFolder()).thenReturn("discord-uploads");
        status = mock(RelayStatusCache.class);
        when(status.maxUploadSizeMB(RELAY)).thenReturn(OptionalInt.of(500));
        media = mock(FoundryMediaClient.class);
        when(media.upload(any(), any(), anyString(), anyString(), anyString(), anyLong(), any()))
            .thenAnswer(call -> {
                Path file = call.getArgument(1);
                uploaded.add(file);
                assertTrue(Files.exists(file));
                return MAPPER.readTree("{\"success\":true}");
            });
        core = mock(FoundryCoreClient.class);
        when(core.getClients(any())).thenReturn(
            MAPPER.readTree("[{\"clientId\":\"world-client\",\"worldId\":\"lost-mine\"}]"));

        input = new AttachmentInput();
        input.config = config;
        input.status = status;
        input.media = media;
        input.core = core;
        input.cdn = new OkHttpClient.Builder()
            .addInterceptor(chain -> new Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(ResponseBody.create(served, MediaType.get("image/png")))
                .build())
            .build();

        guild = new GuildConfig();
        guild.guildId = "42";
        guild.clientId = "world-client";
        guild.relayUrl = RELAY;
    }

    private static AttachmentInput.Attachment png(String url, long declared) {
        return new AttachmentInput.Attachment(url, "My Map (v2).final.png", "image/png", declared);
    }

    @Test
    void aFileFromAnotherHostIsRefused() {
        CapabilityException refused = assertThrows(CapabilityException.class,
            () -> input.uploadToWorldFolder(guild, png("https://example.com/map.png", 10), "user-1"));
        assertTrue(refused.getMessage().contains("attached in Discord"), refused.getMessage());
        assertThrows(CapabilityException.class,
            () -> input.uploadToWorldFolder(guild, png("http://cdn.discordapp.com/a/b/map.png", 10), "user-1"));
        verify(media, never()).upload(any(), any(), anyString(), anyString(), anyString(), anyLong(), any());
    }

    @Test
    void aTypeOutsideTheListIsRefused() {
        AttachmentInput.Attachment svg = new AttachmentInput.Attachment(CDN_URL, "map.svg", "image/svg+xml", 10);
        CapabilityException refused = assertThrows(CapabilityException.class,
            () -> input.uploadToWorldFolder(guild, svg, "user-1"));
        assertEquals(CapabilityException.Kind.BAD_VALUE, refused.getKind());
        assertEquals("video/webm", AttachmentInput.check(
            new AttachmentInput.Attachment(CDN_URL, "a.webm", "video/webm; codecs=vp9", 10)));
    }

    @Test
    void aFileOverTheLimitStopsAtTheLimitWhenTheDeclaredSizeIsSmall() throws Exception {
        when(config.uploadMaxMb()).thenReturn(1);
        served = new byte[(int) (3 * MB)];
        Set<Path> before = tempFiles();

        CapabilityException refused = assertThrows(CapabilityException.class,
            () -> input.uploadToWorldFolder(guild, png(CDN_URL, 10), "user-1"));
        assertTrue(refused.getMessage().contains("upload limit of 1 MB"), refused.getMessage());
        verify(media, never()).upload(any(), any(), anyString(), anyString(), anyString(), anyLong(), any());
        assertEquals(before, tempFiles(), "the partial temp file stays after the stop");
    }

    private static Set<Path> tempFiles() throws Exception {
        try (Stream<Path> files = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            return files.filter(file -> {
                String name = file.getFileName().toString();
                return name.startsWith("discord-upload-") && name.endsWith(".part");
            }).collect(Collectors.toSet());
        }
    }

    @Test
    void aFileWithNoContentTypeGetsTheTypeOfItsExtension() {
        assertEquals("image/png", AttachmentInput.check(new AttachmentInput.Attachment(CDN_URL, "map.PNG", null, 10)));
        assertEquals("image/jpeg", AttachmentInput.check(new AttachmentInput.Attachment(CDN_URL, "a.jpeg", "", 10)));
        assertEquals("video/webm", AttachmentInput.check(new AttachmentInput.Attachment(CDN_URL, "a.webm", null, 10)));
        assertThrows(CapabilityException.class,
            () -> AttachmentInput.check(new AttachmentInput.Attachment(CDN_URL, "map.svg", null, 10)));
        assertThrows(CapabilityException.class,
            () -> AttachmentInput.check(new AttachmentInput.Attachment(CDN_URL, "png", null, 10)));
    }

    @Test
    void theUploadGoesToTheWorldFolderAsTheLinkedUser() {
        served = new byte[4321];
        input.uploadToWorldFolder(guild, png(CDN_URL, 4321), "user-1");

        verify(media).upload(eq(guild), any(), eq("image/png"), eq("discord-uploads/lost-mine"),
            any(), eq(4321L), eq("user-1"));
        assertEquals(1, uploaded.size());
        assertFalse(Files.exists(uploaded.get(0)), "the temp file stays after the upload");
    }

    @Test
    void theTempFileGoesAfterAFailedUpload() {
        doAnswer(call -> {
            uploaded.add(call.getArgument(1));
            throw new RelayException("Internal error", 500, true);
        }).when(media).upload(any(), any(), anyString(), anyString(), anyString(), anyLong(), any());
        assertThrows(RelayException.class, () -> input.uploadToWorldFolder(guild, png(CDN_URL, 10), "user-1"));
        assertFalse(Files.exists(uploaded.get(0)));
    }

    @Test
    void theLimitIsTheSmallerOfTheSettingAndTheRelay() {
        AttachmentInput.World world = input.world(guild);
        assertEquals(500, input.capMb(guild, world));
        when(status.maxUploadSizeMB(RELAY)).thenReturn(OptionalInt.of(100));
        assertEquals(100, input.capMb(guild, world));
        when(config.uploadMaxMb()).thenReturn(50);
        assertEquals(50, input.capMb(guild, world));
    }

    @Test
    void theWorldLimitLowersTheLimitWhenTheRelayGivesIt() throws Exception {
        when(core.getClients(any())).thenReturn(MAPPER.readTree(
            "[{\"clientId\":\"world-client\",\"worldId\":\"lost-mine\",\"maxUploadSizeMB\":250}]"));
        assertEquals(250, input.capMb(guild, input.world(guild)));

        when(core.getClients(any())).thenReturn(
            MAPPER.readTree("[{\"clientId\":\"world-client\",\"worldId\":\"lost-mine\"}]"));
        assertEquals(500, input.capMb(guild, input.world(guild)));
    }

    @Test
    void aFileOverTheWorldLimitIsRefusedBeforeTheDownload() throws Exception {
        when(core.getClients(any())).thenReturn(MAPPER.readTree(
            "[{\"clientId\":\"world-client\",\"worldId\":\"lost-mine\",\"maxUploadSizeMB\":250}]"));
        int[] downloads = {0};
        input.cdn = input.cdn.newBuilder().addInterceptor(chain -> {
            downloads[0]++;
            return chain.proceed(chain.request());
        }).build();

        CapabilityException refused = assertThrows(CapabilityException.class,
            () -> input.uploadToWorldFolder(guild, png(CDN_URL, 300 * MB), "user-1"));
        assertTrue(refused.getMessage().contains("upload limit of 250 MB"), refused.getMessage());
        assertEquals(0, downloads[0]);
    }

    /** The bot has 2 upload slots for all guilds, thus a download must end. */
    @Test
    void theDownloadHasATotalTimeLimit() throws Exception {
        long[] limitNanos = {-1};
        OkHttpClient.Builder builder = input.cdn.newBuilder();
        // In front of the interceptor that serves the file, which calls no later one.
        builder.interceptors().add(0, chain -> {
            limitNanos[0] = chain.call().timeout().timeoutNanos();
            return chain.proceed(chain.request());
        });
        input.cdn = builder.build();

        input.uploadToWorldFolder(guild, png(CDN_URL, 10 * MB), "user-1");

        assertEquals(java.time.Duration.ofSeconds(70).toNanos(), limitNanos[0]);
        assertEquals(java.time.Duration.ofSeconds(30), AttachmentInput.downloadTimeout(0));
        assertEquals(java.time.Duration.ofSeconds(34), AttachmentInput.downloadTimeout(1));
    }

    /** A host with 3 Mbit each second must get a 100 MB file, and no download is longer than the interaction. */
    @Test
    void theTimeLimitCoversASlowHostAndEndsBeforeTheInteraction() {
        long seconds = AttachmentInput.downloadTimeout(100L * MB).toSeconds();
        assertTrue(100 * 8 / 3.0 < seconds, seconds + " s for 100 MB");
        assertEquals(java.time.Duration.ofSeconds(840), AttachmentInput.downloadTimeout(500L * MB));
    }

    @Test
    void aRefusedSlotSendsNoRelayCall() throws Exception {
        input.slots.drainPermits();
        assertThrows(CapabilityException.class,
            () -> input.uploadToWorldFolder(guild, png(CDN_URL, 10), "user-1"));
        verify(core, never()).getClients(any());
        verify(status, never()).maxUploadSizeMB(anyString());
    }

    @Test
    void aRelayWithNoLimitGetsNoUpload() {
        when(status.maxUploadSizeMB(RELAY)).thenReturn(OptionalInt.empty());
        CapabilityException refused = assertThrows(CapabilityException.class,
            () -> input.uploadToWorldFolder(guild, png(CDN_URL, 10), "user-1"));
        assertTrue(refused.getMessage().contains("relay must be version 4.0.0 or later"), refused.getMessage());
    }

    @Test
    void a413ReadsTheStatusAgainAndNamesTheRelayLimit() {
        failWith(new RelayException("Request body too large", 413, true));
        CapabilityException refused = assertThrows(CapabilityException.class,
            () -> input.uploadToWorldFolder(guild, png(CDN_URL, 10), "user-1"));
        assertTrue(refused.getMessage().contains("MAX_UPLOAD_SIZE_MB"), refused.getMessage());
        verify(status).forget(RELAY);
    }

    @Test
    void a413ForAnOldModuleAsksForTheModuleUpdate() {
        failWith(new RelayException("The connected Foundry module accepts uploads of at most 250 MB. "
            + "Update the module to 4.0.0 or later.", 413, true));
        CapabilityException refused = assertThrows(CapabilityException.class,
            () -> input.uploadToWorldFolder(guild, png(CDN_URL, 10), "user-1"));
        assertTrue(refused.getMessage().contains("update the Foundry module to version 4.0.0"), refused.getMessage());
    }

    @Test
    void aTimeoutSaysTheFileIsTooLargeForTheConnection() {
        failWith(new RelayException("Request timed out", 504, true));
        CapabilityException refused = assertThrows(CapabilityException.class,
            () -> input.uploadToWorldFolder(guild, png(CDN_URL, 10), "user-1"));
        assertTrue(refused.getMessage().contains("too large for this connection"), refused.getMessage());
    }

    @Test
    void aMissingUploadPermissionGivesThePermissionMessage() {
        failWith(new RelayException("User 'Sam' needs the 'FILES_UPLOAD' permission to upload files", 403, true));
        CapabilityException refused = assertThrows(CapabilityException.class,
            () -> input.uploadToWorldFolder(guild, png(CDN_URL, 10), "user-1"));
        assertEquals(CapabilityException.Kind.PERMISSION, refused.getKind());
        assertTrue(refused.getMessage().contains("\"Upload Files\" permission"), refused.getMessage());
        assertTrue(refused.getMessage().contains("image URL"), refused.getMessage());
    }

    @Test
    void theFileNameIsSafe() {
        assertEquals("My-Map-v2-final-abc.png", AttachmentInput.safeFileName("My Map (v2).final.PNG", "image/png", "abc"));
        assertEquals("file-abc.jpg", AttachmentInput.safeFileName("../..", "image/jpeg", "abc"));
        assertEquals("file-abc.mp4", AttachmentInput.safeFileName(null, "video/mp4", "abc"));
    }

    @Test
    void theWorldFolderFallsBackToTheClientId() throws Exception {
        assertEquals("discord-uploads/lost-mine", input.worldFolder(input.world(guild)));
        when(core.getClients(any())).thenReturn(MAPPER.readTree("[]"));
        assertEquals("discord-uploads/world-client", input.worldFolder(input.world(guild)));
    }

    @Test
    void theStateTextKeepsTheFile() {
        AttachmentInput.Attachment file = png(CDN_URL, 77);
        assertEquals(file, AttachmentInput.Attachment.fromJson(file.toJson()));
        assertEquals(null, AttachmentInput.Attachment.fromJson("not json"));
    }

    private void failWith(RelayException failure) {
        doThrow(failure).when(media).upload(any(), any(), anyString(), anyString(), anyString(), anyLong(), any());
    }
}
