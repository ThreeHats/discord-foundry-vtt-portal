package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BotHookTest {

    @Test
    void sendEphemeralSendsTheEmbedPrivately() {
        BotHook hook = mock(BotHook.class, CALLS_REAL_METHODS);
        BotHookAction action = mock(BotHookAction.class);
        MessageEmbed embed = mock(MessageEmbed.class);
        when(hook.sendMessageEmbeds(embed)).thenReturn(action);
        when(action.setEphemeral(anyBoolean())).thenReturn(action);

        hook.sendEphemeral(embed);

        InOrder order = inOrder(hook, action);
        order.verify(hook).sendMessageEmbeds(embed);
        order.verify(action).setEphemeral(true);
        order.verify(action).queue();
        verify(action, never()).setEphemeral(false);
    }
}
