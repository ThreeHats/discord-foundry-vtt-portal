package io.github.threehats.portal.relay;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.persistence.GuildConfig;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Uploads the files of Discord users to the Foundry data folder through the relay. */
@ApplicationScoped
public class FoundryMediaClient {

    @Inject
    FoundryRelayClient client;

    /**
     * Uploads a file to the Foundry data folder with the binary transport of {@code POST /upload}.
     *
     * <p>The body is the raw file. Every other value goes in the query. The call never replaces
     * a file that exists.
     *
     * @param folder   the target folder in the data folder
     * @param filename the name of the new file
     * @param bytes    the file size, which sets the timeout
     */
    public JsonNode upload(GuildConfig guild, Path file, String mimeType, String folder, String filename,
                           long bytes, String userId) {
        Map<String, String> qp = new LinkedHashMap<>();
        qp.put("path", folder);
        qp.put("filename", filename);
        qp.put("source", "data");
        qp.put("mimeType", mimeType);
        qp.put("overwrite", "false");
        qp.putAll(params(userId));
        return client.postFile(guild, "/upload", file, mimeType, qp, uploadTimeout(bytes));
    }

    /**
     * The time an upload can take: 100 seconds plus 3 seconds for each MB.
     *
     * <p>The relay reads the body and then waits for the module for at most 60 seconds plus
     * 2 seconds for each MB. The bot waits longer, thus it never stops before the relay
     * answers.
     */
    static Duration uploadTimeout(long bytes) {
        long mb = (bytes + (1L << 20) - 1) >> 20;
        return Duration.ofSeconds(100 + 3 * mb);
    }

    /**
     * The Foundry module runs in a GM browser, so every call carries GM authority until a
     * userId lowers it. A call without a userId skips the module's permission checks.
     */
    private static Map<String, String> params(String userId) {
        Map<String, String> qp = new HashMap<>();
        if (userId != null && !userId.isBlank()) qp.put("userId", userId);
        return qp;
    }
}
