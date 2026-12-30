package io.github.threehats.portal.persistence;

import com.sun.net.httpserver.HttpServer;
import io.github.threehats.portal.bot.SlashCommandRouter;
import io.github.threehats.portal.interaction.TestBotInteraction;
import io.github.threehats.portal.interaction.TestBotSelectInteraction;
import io.github.threehats.portal.service.KeyCipher;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.enterprise.context.control.ActivateRequestContext;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
@TestProfile(DbTestProfile.class)
@Tag("db")
class UserWorldDbTest {
    private static final String GUILD = UUID.randomUUID().toString().substring(0, 18);
    private static final String SCOPE = GUILD + "/101";

    @Inject GuildConfigRepository guilds;
    @Inject UserMappingRepository users;
    @Inject InteractionWorld world;
    @Inject SlashCommandRouter router;
    @Inject KeyCipher cipher;

    private StringSelectMenu menu(String member) {
        TestBotInteraction command = new TestBotInteraction("switch-world", member, SCOPE, false, Map.of());
        router.route(command);
        assertEquals(Boolean.TRUE, command.getDeferredEphemeral());
        return (StringSelectMenu) command.getCapturedComponents().getFirst().getComponents().getFirst();
    }

    private TestBotSelectInteraction pick(StringSelectMenu menu, int index, String member, long id) {
        var click = new TestBotSelectInteraction(menu.getCustomId(),
            List.of(menu.getOptions().get(index).getValue()), member, SCOPE, false) {
            @Override public long interactionId() { return id; }
        };
        router.routeSelect(click);
        return click;
    }

    @Test
    @ActivateRequestContext
    void switchChangesOnlyTheCallersRosterAndKeepsTheSharedStreams() throws Exception {
        AtomicBoolean online = new AtomicBoolean(true);
        HttpServer relay = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        relay.createContext("/", exchange -> {
            boolean second = String.valueOf(exchange.getRequestURI().getQuery()).contains("clientId=b");
            String body = switch (exchange.getRequestURI().getPath()) {
                case "/clients" -> """
                    {"clients":[{"clientId":"a","worldTitle":"First","isOnline":true},
                                {"clientId":"b","worldTitle":"Second","isOnline":%s},
                                {"clientId":"c","worldTitle":"Third","isOnline":false}]}
                    """.formatted(online.get());
                case "/user" -> "{\"data\":{\"_id\":\"player\",\"role\":1}}";
                case "/search" -> """
                    {"results":[{"uuid":"Actor.%s","name":"%s","subType":"character"}]}
                    """.formatted(second ? "B" : "A", second ? "Ranger" : "Wizard");
                default -> "{}";
            };
            byte[] data = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, data.length);
            exchange.getResponseBody().write(data);
            exchange.close();
        });
        relay.start();
        try {
            GuildConfig shared = guilds.inTransaction(() -> {
                GuildConfig row = new GuildConfig();
                row.guildId = SCOPE;
                row.clientId = "a";
                row.relayUrl = "http://127.0.0.1:" + relay.getAddress().getPort();
                row.storeApiKey(cipher, "test-key");
                row.sseEnabled = true;
                row.rollChannelId = "700";
                guilds.persist(row);
                for (String id : List.of("a", "b")) {
                    users.saveCodeLink(SCOPE, id, "42", "player", "Player", 1);
                    users.setActiveActor(SCOPE, id, "42", "Actor." + id.toUpperCase());
                }
                return row;
            });

            StringSelectMenu first = menu("42");
            assertEquals(2, first.getOptions().size());
            assertTrue(first.getOptions().getFirst().isDefault());
            assertEquals("Invalid world menu", pick(first, 1, "43", 10).getCapturedEmbeds().getFirst().getTitle());
            var selected = pick(first, 1, "42", 20);
            assertEquals("World selected", selected.getCapturedEditedEmbeds().getFirst().getTitle());
            assertEquals("Ranger", roster(selected));
            assertTrue(world.begin(SCOPE, "42", 15));
            assertFalse(world.begin(SCOPE, "42", 21));
            GuildConfig second = guilds.findByGuildId(SCOPE).orElseThrow();
            assertEquals("b", second.clientId);
            assertNull(second.rollChannelId);
            assertFalse(second.sseEnabled);
            assertEquals("42", second.personalUserId);
            assertEquals("a", guilds.findShared(SCOPE).orElseThrow().clientId);
            assertNull(world.choose(shared, "42", "a", 19));
            assertEquals("b", guilds.findByGuildId(SCOPE).orElseThrow().clientId);
            assertTrue(users.saveCodeLinkOfPairing(second, "42", "player", "Player", 1));
            assertFalse(users.saveCodeLinkOfPairing(second, "43", "player", "Player", 1));

            assertTrue(menu("43").getOptions().getFirst().isDefault());
            assertTrue(menu("42").getOptions().get(1).isDefault());
            world.begin(GUILD + "/102", "42", 0);
            assertNull(world.current(GUILD + "/102"));
            GuildConfig stillShared = guilds.findShared(SCOPE).orElseThrow();
            assertEquals("a", stillShared.clientId);
            assertEquals("700", stillShared.rollChannelId);
            assertTrue(stillShared.sseEnabled);

            var back = pick(menu("42"), 0, "42", 30);
            assertEquals("Wizard", roster(back));
            assertFalse(users.saveCodeLinkOfPairing(second, "42", "player", "Player", 1));
            var before = menu("42");
            online.set(false);
            assertEquals("World unavailable", pick(before, 1, "42", 40).getCapturedEditedEmbeds().getFirst().getTitle());
            assertTrue(menu("42").getOptions().getFirst().isDefault());

            var unlinked = pick(menu("43"), 0, "43", 50);
            assertTrue(unlinked.getCapturedEditedEmbeds().getFirst().getDescription().contains("/link"));
            assertTrue(unlinked.getCapturedComponents().isEmpty());
            guilds.inTransaction(() -> { guilds.upsert(shared); return null; });
            assertNull(guilds.inTransaction(() -> guilds.getEntityManager().find(UserWorld.class,
                new UserWorld.Key(SCOPE, "42"))));
        } finally {
            relay.stop(0);
            guilds.inTransaction(() -> {
                users.deleteGuild(SCOPE);
                return guilds.deleteById(SCOPE);
            });
        }
    }

    private String roster(TestBotSelectInteraction result) {
        var picker = (StringSelectMenu) result.getCapturedComponents().getFirst().getComponents().getFirst();
        assertEquals("sheet:actor", picker.getCustomId());
        assertEquals(1, picker.getOptions().size());
        assertTrue(picker.getOptions().getFirst().isDefault());
        return picker.getOptions().getFirst().getLabel();
    }
}
