package io.github.threehats.portal.commands;

import io.github.threehats.portal.interaction.BotHook;
import io.github.threehats.portal.interaction.BotHookAction;
import io.github.threehats.portal.interaction.CaptureHook;
import io.github.threehats.portal.interaction.TestBotInteraction;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.service.ActorLookupService;
import io.github.threehats.portal.service.GuildContextService;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Proves that a section of {@code /sheet} answers only the user who opened it. */
class SheetSectionPrivacyTest {

    private static final String GUILD = "900";
    private static final String USER = "111111111111111111";

    /** Records each follow-up and its private flag when the handler queues it. */
    private static final class FlagHook extends CaptureHook {
        final List<Boolean> flags = new ArrayList<>();

        @Override
        public BotHookAction sendMessageEmbeds(MessageEmbed first, MessageEmbed... rest) {
            return new BotHookAction() {
                private boolean ephemeral;

                public BotHookAction addEmbeds(MessageEmbed... embeds) { return this; }

                @Override
                public BotHookAction setEphemeral(boolean ephemeral) {
                    this.ephemeral = ephemeral;
                    return this;
                }

                public void queue() { flags.add(ephemeral); }
            };
        }
    }

    private static final class Click extends TestBotInteraction {
        final FlagHook hook = new FlagHook();

        Click() { super("sheet", USER, GUILD, false, Map.of()); }

        @Override
        public boolean fromComponent() { return true; }

        @Override
        public BotHook getHook() { return hook; }
    }

    private SheetHub sheet;

    @BeforeEach
    void setUp() throws Exception {
        GuildConfig guild = new GuildConfig();
        guild.guildId = GUILD;
        GuildContextService guildCtx = mock(GuildContextService.class);
        when(guildCtx.resolve(any())).thenReturn(Optional.of(guild));
        // No character: every section answers with the "No character" card.
        ActorLookupService actorLookup = mock(ActorLookupService.class);
        when(actorLookup.getActorDetails(any(), anyString())).thenReturn(null);

        SheetSections sections = new SheetSections();
        set(sections, "actorLookup", actorLookup);
        sheet = new SheetHub();
        set(sheet, "guildCtx", guildCtx);
        set(sheet, "sections", sections);
    }

    private static void set(Object target, String name, Object value) throws Exception {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException e) {
                // The field is on a superclass.
            }
        }
        throw new NoSuchFieldException(name);
    }

    @Test
    void everySectionDefersPrivatelyAndAnswersPrivately() {
        for (SheetSection section : SheetSection.values()) {
            String id = SheetHub.SECTION + section.value;
            Click click = new Click();

            assertEquals(true, sheet.runLocal(click, id), id);

            assertEquals(Boolean.TRUE, click.getDeferredEphemeral(), id);
            assertEquals(List.of(true), click.hook.flags, id);
        }
    }
}
