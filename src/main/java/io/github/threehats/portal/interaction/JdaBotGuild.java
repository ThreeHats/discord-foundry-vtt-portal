package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.events.interaction.ModalInteractionEvent;
import net.dv8tion.jda.api.interactions.Interaction;
import net.dv8tion.jda.api.interactions.components.ComponentInteraction;

public record JdaBotGuild(String id, long sourceMessageId) implements BotGuild {
    public static JdaBotGuild from(Interaction event) {
        if (event.getGuild() == null) return null;
        long source = 0;
        if (event instanceof ComponentInteraction component) source = component.getMessageIdLong();
        if (event instanceof ModalInteractionEvent modal && modal.getMessage() != null) {
            source = modal.getMessage().getIdLong();
        }
        return new JdaBotGuild(WorldScope.key(event.getGuild().getId(), event.getChannel()), source);
    }

    public String getId() { return id; }
}
