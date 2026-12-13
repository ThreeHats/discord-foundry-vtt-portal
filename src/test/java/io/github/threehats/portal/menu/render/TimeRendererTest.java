package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.RenderKind;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves that the card reads the recorded relay answers of {@code GET /time}. */
class TimeRendererTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** The recorded answer of a world with Simple Calendar. */
    private static final String CALENDAR = """
        { "source": "simple-calendar", "worldTime": 86400, "display": "January 02, 1970 00:00:00",
          "components": { "year": 1970, "month": 1, "monthName": "January", "day": 2, "weekday": 5,
                          "weekdayName": "Friday", "hour": 0, "minute": 0, "second": 0,
                          "seasonName": "Winter" },
          "sunrise": 108000, "sunset": 151200,
          "moons": [ { "name": "Moon", "phase": "Waning Crescent", "icon": "waning-crescent" } ],
          "type": "get-time-result", "requestId": "get-time_1" }
        """;

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String field(MessageEmbed embed, String name) {
        return embed.getFields().stream().filter(f -> name.equals(f.getName()))
            .map(MessageEmbed.Field::getValue).findFirst().orElse(null);
    }

    @Test
    @DisplayName("a calendar answer shows the date, the weekday, the season and the moons")
    void readsTheRecordedAnswer() {
        MessageEmbed embed = Renderers.render(RenderKind.TIME, RenderInput
            .of(json(CALENDAR)).withTitle("Current world time")).embeds().get(0);

        assertEquals("Current world time", embed.getTitle());
        assertEquals("**January 02, 1970 00:00:00**", embed.getDescription());
        assertEquals("Friday", field(embed, "Weekday"));
        assertEquals("Winter", field(embed, "Season"));
        assertEquals("Moon: Waning Crescent", field(embed, "Moons"));
        assertEquals("1d 00:00:00", field(embed, "World time"));
        assertEquals("Calendar: simple-calendar", embed.getFooter().getText());
        assertTrue(embed.isSendable());
    }

    @Test
    @DisplayName("a world with no calendar shows the elapsed time")
    void readsAWorldWithNoCalendar() {
        MessageEmbed embed = TimeRenderer.render(json("""
            { "source": "world-time", "worldTime": 93784, "display": null, "components": null }
            """), null).embeds().get(0);

        assertEquals("World time", embed.getTitle());
        assertEquals("**1d 02:03:04**", embed.getDescription());
        assertEquals("No calendar module", embed.getFooter().getText());
    }
}
