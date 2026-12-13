package io.github.threehats.portal.interaction;

import io.github.threehats.portal.format.EmbedFactory;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Proves that a reply through a synthetic interaction keeps the private flag of the caller. */
class SyntheticReplyTest {

    /** Records the title of each card and its private flag when the caller queues it. */
    private static final class FlagHook extends CaptureHook {
        final List<String> sent = new ArrayList<>();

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

                public void queue() { sent.add((ephemeral ? "private:" : "public:") + first.getTitle()); }
            };
        }
    }

    private static final class HookButton extends TestBotButtonInteraction {
        private final FlagHook hook = new FlagHook();

        HookButton() { super("x", "u1", "g1", false); }

        @Override
        public BotHook getHook() { return hook; }
    }

    private static MessageEmbed card(String title) {
        return EmbedFactory.error(title, "Text.");
    }

    @Test
    void keepsThePrivateFlagThatTheCallerSets() {
        HookButton button = new HookButton();
        BotInteraction event = SyntheticInteraction.from(button).build();

        event.reply(card("No link")).setEphemeral(true).queue();
        event.reply(card("Hello")).queue();

        assertEquals(List.of("private:No link", "public:Hello"), button.hook.sent);
    }

    @Test
    void keepsAPrivateCopyPrivate() {
        HookButton button = new HookButton();
        BotInteraction event = SyntheticInteraction.from(button).ephemeral().build();

        event.reply(card("Hello")).queue();

        assertEquals(List.of("private:Hello"), button.hook.sent);
    }

    @Test
    void repliesPrivatelyBeforeAndAfterTheAcknowledgement() {
        HookButton button = new HookButton();
        BotInteraction event = SyntheticInteraction.from(button).acknowledgeWith(() -> { }).build();

        event.replyPrivately(card("First"));
        event.replyPrivately(card("Second"));

        assertEquals(List.of("private:First", "private:Second"), button.hook.sent);
    }
}
