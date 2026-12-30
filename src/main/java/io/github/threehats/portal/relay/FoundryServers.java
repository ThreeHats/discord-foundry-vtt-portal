package io.github.threehats.portal.relay;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.github.threehats.portal.config.BotConfig;
import io.github.threehats.portal.persistence.ActorMessageRepository;
import io.github.threehats.portal.persistence.GuildConfig;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A server is a local name for a group of worlds. A bare name matches the
 * module's customName. Explicit entries match the world's id or title.
 * Only one online world may claim a configured server at a time.
 */
@ApplicationScoped
public class FoundryServers {
    public static final FoundryServers UNRESTRICTED = new FoundryServers(List.of());

    @Inject ActorMessageRepository actorMessages;

    private final Map<String, Set<String>> worldsByServer = new HashMap<>();
    private final Map<String, Directory> directories = new ConcurrentHashMap<>();

    private record Directory(GuildConfig pairing, Map<String, String> clients) {}

    @Inject
    public FoundryServers(BotConfig config) {
        this(config.foundryServers().orElse(List.of()));
    }

    public FoundryServers(List<String> configured) {
        for (String entry : configured) {
            String[] parts = normalize(entry).split(":", 2);
            String server = parts[0].strip();
            if (server.isEmpty() || (parts.length == 2 && parts[1].isBlank())) {
                throw new IllegalArgumentException("Expected server or server:world in BOT_FOUNDRY_SERVERS");
            }
            Set<String> worlds = worldsByServer.computeIfAbsent(server, key -> new HashSet<>());
            if (parts.length == 2) worlds.add(parts[1].strip());
        }
    }

    private static String normalize(String name) {
        return name.strip().toLowerCase(Locale.ROOT);
    }

    public boolean restricted() {
        return !worldsByServer.isEmpty();
    }

    private Set<String> matches(JsonNode client) {
        String custom = normalize(client.path("customName").asText(""));
        String id = normalize(client.path("worldId").asText(""));
        String title = normalize(client.path("worldTitle").asText(""));
        Set<String> matches = new HashSet<>();
        worldsByServer.forEach((server, worlds) -> {
            if (worlds.isEmpty() ? server.equals(custom) : worlds.contains(id) || worlds.contains(title)) {
                matches.add(server);
            }
        });
        return matches;
    }

    /** Display the configured server alongside the world returned by the relay. */
    public String label(JsonNode client) {
        String title = client.path("worldTitle").asText(client.path("worldId").asText(client.path("clientId").asText()));
        Set<String> servers = matches(client);
        return servers.size() == 1 ? servers.iterator().next() + " / " + title : title;
    }

    /** Replace the directory for this pairing and return only unambiguous online clients. */
    public JsonNode filter(GuildConfig guild, JsonNode clients) {
        if (!restricted()) return clients;
        var visible = JsonNodeFactory.instance.arrayNode();
        Map<String, JsonNode> byName = new LinkedHashMap<>();
        Set<String> conflicts = new HashSet<>();
        if (clients != null && clients.isArray()) {
            for (JsonNode client : clients) {
                if (!client.path("isOnline").asBoolean()) continue;
                Set<String> matches = matches(client);
                if (matches.size() != 1) {
                    conflicts.addAll(matches);
                    continue;
                }
                String name = matches.iterator().next();
                if (byName.putIfAbsent(name, client) != null) conflicts.add(name);
            }
        }
        Map<String, String> active = new HashMap<>();
        byName.forEach((name, client) -> {
            String id = client.path("clientId").asText("");
            if (!id.isBlank() && !conflicts.contains(name)) {
                active.put(name, id);
                visible.add(client);
            }
        });
        directories.put(guild.guildId, new Directory(guild, Map.copyOf(active)));
        return visible;
    }

    public void forget(String guildId) {
        directories.remove(guildId);
    }

    private Map<String, String> clients(GuildConfig guild) {
        Directory directory = directories.get(guild.guildId);
        return directory != null && directory.pairing().samePairing(guild) ? directory.clients() : Map.of();
    }

    /** A stored id cannot authorize itself after a restart or a change to the list. */
    public boolean permits(GuildConfig guild) {
        if (!restricted()) return true;
        return guild.clientId != null && guild.foundryServer != null
            && guild.clientId.equals(clients(guild).get(guild.foundryServer));
    }

    /** Select a server only from a fresh relay list, including on a menu click. */
    public String serverFor(GuildConfig guild, String clientId) {
        return restricted() ? clients(guild).entrySet().stream()
            .filter(entry -> entry.getValue().equals(clientId)).map(Map.Entry::getKey).findFirst()
            .orElseThrow(() -> new RelayException("This Foundry server is unavailable or not allowed.", 403, true))
            : null;
    }

    public void select(GuildConfig guild, String clientId) {
        guild.foundryServer = serverFor(guild, clientId);
        if (restricted() && guild.clientId != null && !guild.clientId.equals(clientId)) {
            // The new world can reuse the same actor and encounter ids.
            guild.sceneMessageId = null;
            guild.encounterId = null;
            guild.encounterMessageId = null;
            if (actorMessages != null) actorMessages.delete("guildId", guild.guildId);
        }
        guild.clientId = clientId;
    }

    /** Follow the saved server. Never move a configured channel to a different server by availability. */
    public String currentClient(GuildConfig guild) {
        Map<String, String> online = clients(guild);
        if (guild.foundryServer != null) return online.get(guild.foundryServer);
        if (guild.clientId != null) return online.containsValue(guild.clientId) ? guild.clientId : null;
        return worldsByServer.size() == 1 && online.size() == 1 ? online.values().iterator().next() : null;
    }
}
