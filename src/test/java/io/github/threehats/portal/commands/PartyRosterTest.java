package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.format.Emojis;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryDnd5eClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The roster reads the sheets on the reader pool and keeps the order of the party. */
class PartyRosterTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String VEX = """
        {"data": {"stats": {"name": "Vex", "hp": {"value": 7, "max": 10}}}}""";

    private final PartyCommands party = new PartyCommands();
    private final CountDownLatch release = new CountDownLatch(1);

    @BeforeEach
    void setUp() {
        party.coreClient = mock(FoundryCoreClient.class);
        party.dnd5eClient = mock(FoundryDnd5eClient.class);
        party.userMappingRepo = mock(UserMappingRepository.class);
        party.rosterTimeoutMs = 1500;
        party.start();
        when(party.userMappingRepo.findVerifiedInWorld(anyString(), anyString())).thenReturn(List.of());
    }

    @AfterEach
    void tearDown() {
        release.countDown();
        party.stop();
    }

    private GuildConfig guild(String id, String users) throws Exception {
        GuildConfig guild = new GuildConfig();
        guild.guildId = id;
        guild.clientId = "client-" + id;
        List<JsonNode> list = new ArrayList<>();
        MAPPER.readTree(users).forEach(list::add);
        when(party.coreClient.usersOrEmpty(eq(guild), any())).thenReturn(list);
        return guild;
    }

    @Test
    void aSlowSheetGivesTheSlowRowInItsPlace() throws Exception {
        GuildConfig guild = guild("900", """
            [{"id": "u-alice", "name": "alice", "role": 1, "character": "Actor.vex"},
             {"id": "u-bob", "name": "bob", "role": 1, "character": "Actor.slow"},
             {"id": "u-cara", "name": "cara", "role": 1, "character": "Actor.cara"}]""");
        when(party.dnd5eClient.getActorDetails(any(), anyString(), anyString(), any()))
            .thenReturn(MAPPER.readTree(VEX));
        when(party.dnd5eClient.getActorDetails(any(), eq("Actor.slow"), anyString(), any())).thenAnswer(call -> {
            release.await();
            return MAPPER.readTree("{}");
        });

        List<PartyCommands.Row> rows = party.roster(guild);

        assertEquals(List.of("u-alice", "u-bob", "u-cara"),
            rows.stream().map(row -> row.member().userId()).toList());
        assertEquals("Vex", rows.get(0).name());
        assertNull(rows.get(1).name());
        assertEquals("Vex", rows.get(2).name());
    }

    /** Gives the bot an icon for each of four conditions, as an upload to Discord does. */
    @SuppressWarnings("unchecked")
    private static Map<String, String> icons() throws Exception {
        Field field = Emojis.class.getDeclaredField("MENTIONS");
        field.setAccessible(true);
        Map<String, String> mentions = (Map<String, String>) field.get(null);
        for (String name : ICONS) {
            mentions.put(name, "<:" + name + ":1234567890123456789>");
        }
        return mentions;
    }

    private static final List<String> ICONS = List.of("cond_prone", "cond_unconscious", "cond_bloodied",
        "cond_poisoned");

    private static final String THORIN = """
        {"data": {"stats": {"name": "Thorin Oakenshield", "hp": {"value": 0, "max": 45}},
          "conditions": [{"id": "prone", "name": "Prone"}, {"id": "unconscious", "name": "Unconscious"},
            {"id": "bloodied", "name": "Bloodied"}, {"id": "poisoned", "name": "Poisoned"},
            {"id": "homebrew", "name": "Cursed by the Raven Queen"}]}}""";

    @Test
    @DisplayName("a row of a small party shows each condition icon whole")
    void aRowShowsEachConditionIcon() throws Exception {
        Map<String, String> mentions = icons();
        try {
            GuildConfig guild = guildOf("A", 4);
            when(party.dnd5eClient.getActorDetails(any(), anyString(), anyString(), any()))
                .thenReturn(MAPPER.readTree(THORIN));

            String row = party.roster(guild).get(0).text();

            for (String name : ICONS) {
                assertTrue(row.contains("<:" + name + ":1234567890123456789>"), row);
            }
            assertTrue(row.endsWith(" *[Cursed by the Raven Queen]*"), row);
        } finally {
            ICONS.forEach(mentions::remove);
        }
    }

    @Test
    @DisplayName("a full roster with long names and many conditions fits the panel and cuts no icon and no marker")
    void aFullRosterFitsThePanel() throws Exception {
        Map<String, String> mentions = icons();
        try {
            StringBuilder users = new StringBuilder("[");
            for (int i = 0; i < PartyCommands.MAX_MEMBERS; i++) {
                users.append(i == 0 ? "" : ",").append("{\"id\": \"u").append(i).append("\", \"name\": \"")
                    .append("u".repeat(100)).append("\", \"role\": 1, \"character\": \"Actor.a").append(i)
                    .append("\"}");
            }
            GuildConfig guild = guild("A", users.append("]").toString());
            when(party.dnd5eClient.getActorDetails(any(), anyString(), anyString(), any()))
                .thenReturn(MAPPER.readTree(THORIN));
            when(party.dnd5eClient.getActorDetails(any(), eq("Actor.a1"), anyString(), any()))
                .thenReturn(MAPPER.readTree(THORIN.replace("Thorin Oakenshield", "N".repeat(300))));

            List<PartyCommands.Row> rows = party.roster(guild);

            String text = PartyCommands.text(rows);
            assertTrue(text.length() <= 3100, "length " + text.length());
            for (PartyCommands.Row row : rows) {
                assertTrue(row.text().length() <= PartyCommands.MAX_ROSTER_TEXT / PartyCommands.MAX_MEMBERS,
                    "length " + row.text().length());
                String rest = row.text().replaceAll("<:\\w+:\\d+>", "");
                assertFalse(rest.contains("<") || rest.contains(">") || rest.contains(":"), row.text());
                assertTrue(row.text().matches("(?s)\\*\\*[^*]+\\*\\* \\*\\(u+…\\)\\*\\n.*"), row.text());
            }
            // The row of a short name has room for some icons, and it tells how many are absent.
            assertTrue(rows.get(0).text().contains("<:cond_prone:1234567890123456789>"), rows.get(0).text());
            assertTrue(rows.get(0).text().matches("(?s).*> \\+\\d$"), rows.get(0).text());
        } finally {
            ICONS.forEach(mentions::remove);
        }
    }

    @Test
    @DisplayName("a guild whose relay does not answer leaves threads for a different guild")
    void aSlowGuildDoesNotEmptyTheRosterOfADifferentGuild() throws Exception {
        StringBuilder users = new StringBuilder("[");
        for (int i = 0; i < 12; i++) {
            users.append(i == 0 ? "" : ",").append("{\"id\": \"u").append(i).append("\", \"name\": \"n")
                .append(i).append("\", \"role\": 1, \"character\": \"Actor.slow").append(i).append("\"}");
        }
        GuildConfig slow = guild("900", users.append("]").toString());
        GuildConfig quick = guild("901", """
            [{"id": "u-alice", "name": "alice", "role": 1, "character": "Actor.vex"}]""");
        AtomicInteger blocked = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();
        CountDownLatch full = new CountDownLatch(PartyCommands.GUILD_READS);
        when(party.dnd5eClient.getActorDetails(eq(slow), anyString(), anyString(), any())).thenAnswer(call -> {
            most.accumulateAndGet(blocked.incrementAndGet(), Math::max);
            full.countDown();
            release.await();
            blocked.decrementAndGet();
            return MAPPER.readTree("{}");
        });
        when(party.dnd5eClient.getActorDetails(eq(quick), anyString(), anyString(), any()))
            .thenReturn(MAPPER.readTree(VEX));

        Thread slowRoster = new Thread(() -> party.roster(slow));
        slowRoster.start();
        assertTrue(full.await(5, TimeUnit.SECONDS), "the slow guild did not start its reads");

        List<PartyCommands.Row> rows = party.roster(quick);

        assertEquals("Vex", rows.get(0).name());
        slowRoster.join(5000);
        assertEquals(PartyCommands.GUILD_READS, most.get());
    }

    private GuildConfig guildOf(String id, int members) throws Exception {
        StringBuilder users = new StringBuilder("[");
        for (int i = 0; i < members; i++) {
            users.append(i == 0 ? "" : ",").append("{\"id\": \"u").append(i).append("\", \"name\": \"n")
                .append(i).append("\", \"role\": 1, \"character\": \"Actor.").append(id).append(i).append("\"}");
        }
        return guild(id, users.append("]").toString());
    }

    @Test
    @DisplayName("a read that the deadline stops while it waits for a thread gives its place back")
    void aReadThatNeverStartsGivesItsPlaceBack() throws Exception {
        party.rosterTimeoutMs = 300;
        GuildConfig a = guildOf("A", PartyCommands.GUILD_READS);
        GuildConfig b = guildOf("B", PartyCommands.GUILD_READS);
        GuildConfig c = guildOf("C", PartyCommands.GUILD_READS);
        CountDownLatch busy = new CountDownLatch(2 * PartyCommands.GUILD_READS);
        when(party.dnd5eClient.getActorDetails(any(), anyString(), anyString(), any())).thenAnswer(call -> {
            if (call.getArgument(0) != c) {
                busy.countDown();
                release.await();
            }
            return MAPPER.readTree(VEX);
        });
        Thread first = new Thread(() -> party.roster(a));
        Thread second = new Thread(() -> party.roster(b));
        first.start();
        second.start();
        assertTrue(busy.await(5, TimeUnit.SECONDS), "the pool did not fill");

        // Each thread of the pool is busy, thus each read of C waits past the deadline.
        List<PartyCommands.Row> late = party.roster(c);
        assertNull(late.get(0).name());
        release.countDown();
        first.join(5000);
        second.join(5000);

        List<PartyCommands.Row> rows = party.roster(c);

        assertEquals(List.of("Vex", "Vex", "Vex", "Vex"), rows.stream().map(PartyCommands.Row::name).toList());
    }

    @Test
    @DisplayName("the user list read uses time of the same deadline as the sheet reads")
    void theUserReadCountsAgainstTheDeadline() throws Exception {
        party.rosterTimeoutMs = 600;
        GuildConfig guild = guildOf("A", 1);
        List<JsonNode> users = party.coreClient.usersOrEmpty(guild, Duration.ofSeconds(1));
        when(party.coreClient.usersOrEmpty(eq(guild), any())).thenAnswer(call -> {
            Thread.sleep(400);
            return users;
        });
        when(party.dnd5eClient.getActorDetails(any(), anyString(), anyString(), any())).thenAnswer(call -> {
            release.await();
            return MAPPER.readTree(VEX);
        });

        long start = System.nanoTime();
        List<PartyCommands.Row> rows = party.roster(guild);
        long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertNull(rows.get(0).name());
        assertTrue(ms < 850, "the roster took " + ms + " ms with a deadline of 600 ms");
    }

    @Test
    @DisplayName("each relay read of a roster has a limit that is not longer than the deadline")
    void eachReadEndsAtTheDeadline() throws Exception {
        assertTrue(new PartyCommands().rosterTimeoutMs <= 4000, "the deadline holds an event thread too long");
        GuildConfig guild = guildOf("A", 1);
        when(party.dnd5eClient.getActorDetails(any(), anyString(), anyString(), any()))
            .thenReturn(MAPPER.readTree(VEX));

        party.roster(guild);

        ArgumentCaptor<Duration> userLimit = ArgumentCaptor.forClass(Duration.class);
        ArgumentCaptor<Duration> sheetLimit = ArgumentCaptor.forClass(Duration.class);
        verify(party.coreClient).usersOrEmpty(eq(guild), userLimit.capture());
        verify(party.dnd5eClient).getActorDetails(eq(guild), eq("Actor.A0"), eq("u0"), sheetLimit.capture());
        for (Duration limit : List.of(userLimit.getValue(), sheetLimit.getValue())) {
            assertTrue(limit.toMillis() > 0 && limit.toMillis() <= party.rosterTimeoutMs, "limit " + limit);
        }
    }

    @Test
    @DisplayName("a name with Markdown marks keeps the layout of its roster row")
    void aNameWithMarksKeepsItsRow() throws Exception {
        GuildConfig guild = guild("A", """
            [{"id": "u1", "name": "al_ice*", "role": 1, "character": "Actor.vex"},
             {"id": "u2", "name": "b*ob", "role": 1, "character": "Actor.slow"}]""");
        when(party.dnd5eClient.getActorDetails(any(), eq("Actor.vex"), anyString(), any())).thenReturn(MAPPER.readTree("""
            {"data": {"stats": {"name": "Vex**", "hp": {"value": 7, "max": 10}},
              "conditions": [{"id": "homebrew", "name": "Cur*sed"}]}}"""));
        when(party.dnd5eClient.getActorDetails(any(), eq("Actor.slow"), anyString(), any()))
            .thenThrow(new IllegalStateException("offline"));

        List<PartyCommands.Row> rows = party.roster(guild);

        assertTrue(rows.get(0).text().startsWith("**Vex\\*\\*** *(al\\_ice\\*)*\n"), rows.get(0).text());
        assertTrue(rows.get(0).text().endsWith("*[Cur\\*sed]*"), rows.get(0).text());
        assertTrue(rows.get(1).text().startsWith("**?** *(b\\*ob)*\n"), rows.get(1).text());
        // The select of the member card shows the name as it is.
        assertEquals("Vex**", rows.get(0).name());
    }
}
