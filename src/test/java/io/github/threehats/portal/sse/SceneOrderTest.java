package io.github.threehats.portal.sse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.service.SceneChannelService;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** Proves that two scene activations of one guild do not render at the same time or out of order. */
class SceneOrderTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final List<Runnable> workers = new ArrayList<>();
    private final GuildConfig guild = new GuildConfig();
    private SseSubscriptionManager manager;
    private SceneChannelService scenes;

    @BeforeEach
    void setUp() throws Exception {
        DiscordBotService bot = mock(DiscordBotService.class);
        JDA jda = mock(JDA.class);
        when(jda.getChannelById(GuildMessageChannel.class, "700")).thenReturn(mock(GuildMessageChannel.class));
        when(bot.getJda()).thenReturn(jda);
        scenes = mock(SceneChannelService.class);
        manager = new SseSubscriptionManager();
        for (var entry : java.util.Map.of("botService", bot, "sceneChannelService", scenes).entrySet()) {
            Field field = SseSubscriptionManager.class.getDeclaredField(entry.getKey());
            field.setAccessible(true);
            field.set(manager, entry.getValue());
        }
        manager.laneExecutor = (Executor) workers::add;
        guild.guildId = "900";
        guild.sceneChannelId = "700";
    }

    private void activate(String sceneId, String name) throws Exception {
        Method handle = SseSubscriptionManager.class.getDeclaredMethod(
            "handleSceneEvent", GuildConfig.class, String.class, JsonNode.class);
        handle.setAccessible(true);
        handle.invoke(manager, guild, "scene-scene-activate",
            MAPPER.readTree("{\"sceneId\":\"" + sceneId + "\",\"name\":\"" + name + "\"}"));
    }

    @Test
    void onlyTheNewestOfTheActivationsThatWaitIsPosted() throws Exception {
        activate("s1", "Cave");
        activate("s2", "Forest");
        activate("s3", "Tower");

        assertEquals(1, workers.size(), "one render of a guild at a time");
        workers.get(0).run();
        verify(scenes).onSceneActivated(guild, "s3", "Tower");
        verifyNoMoreInteractions(scenes);
    }

    @Test
    void aBurstThatFillsTheLaneStillPostsTheNewestScene() throws Exception {
        for (int i = 1; i <= 60; i++) activate("s" + i, "Scene " + i);

        workers.get(0).run();
        verify(scenes).onSceneActivated(guild, "s60", "Scene 60");
        verifyNoMoreInteractions(scenes);
    }

    @Test
    void anActivationAfterTheLastPostIsPostedToo() throws Exception {
        activate("s1", "Cave");
        workers.get(0).run();
        activate("s2", "Forest");
        workers.get(1).run();

        verify(scenes).onSceneActivated(guild, "s1", "Cave");
        verify(scenes).onSceneActivated(guild, "s2", "Forest");
    }
}
