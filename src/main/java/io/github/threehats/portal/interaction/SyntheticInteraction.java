package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.modals.Modal;
import net.dv8tion.jda.api.utils.FileUpload;

import java.util.List;
import java.util.function.Consumer;
import net.dv8tion.jda.api.components.actionrow.ActionRow;

/**
 * Adapts a component interaction (button, select, or modal) into a {@link BotInteraction}.
 * It carries the member, the server and the hook of the component, and no command name and
 * no options. A handler that serves a slash command and a component alike reads it.
 *
 * <p>deferEdit already acknowledged the component. Therefore {@code deferReply} does nothing,
 * and {@code getHook} passes through the hook of the component. The bot sends the handler
 * output as a follow-up message. After {@code deferEdit}, Discord makes every follow-up
 * public by default, even when the hub message was ephemeral. Use
 * {@link Builder#ephemeral()} to force them private.
 *
 * <p>A caller that has not acknowledged the component yet gives the two answers of the
 * component to {@link Builder#acknowledgeWith} and {@link Builder#modalsWith}. One handler
 * body then serves a click and a slash command alike: it calls {@code deferReply} or
 * {@code replyModal} on this interface, and this class turns the call into {@code deferEdit}
 * or {@code openModal} on the component behind it. That is what lets a local action run the
 * same way from a button and from {@code /do}.
 *
 * <p>Discord takes only one first answer. This class holds that rule: the first
 * acknowledgement wins, a second one does nothing, and a modal after an acknowledgement is
 * refused with false.
 */
public final class SyntheticInteraction implements BotInteraction {

    private final BotHook hook;
    private final BotMember member;
    private final BotGuild guild;
    private final Runnable acknowledge;
    private final Consumer<Modal> modals;
    private final boolean fromComponent;
    private boolean acknowledged;

    private SyntheticInteraction(BotHook hook, BotMember member, BotGuild guild,
                                 Runnable acknowledge, Consumer<Modal> modals,
                                 boolean fromComponent) {
        this.hook = hook;
        this.member = member;
        this.guild = guild;
        this.acknowledge = acknowledge;
        this.modals = modals;
        this.fromComponent = fromComponent;
    }

    @Override
    public boolean fromComponent() { return fromComponent; }

    public static Builder from(BotButtonInteraction btn) {
        return new Builder(btn.getHook(), btn.getMember(), btn.getGuild()).fromComponent();
    }

    public static Builder from(BotSelectInteraction sel) {
        return new Builder(sel.getHook(), sel.getMember(), sel.getGuild()).fromComponent();
    }

    public static Builder from(BotModalInteraction modal) {
        return new Builder(modal.getHook(), modal.getMember(), modal.getGuild()).fromComponent();
    }

    /**
     * Copies the user, the server and the hook of an interaction that is already answered.
     *
     * <p>A handler uses this to give a second body the same user and hook. The copy carries no
     * acknowledgement and no modal, because the interaction behind it already gave its first
     * answer.
     */
    public static Builder from(BotInteraction event) {
        Builder builder = new Builder(event.getHook(), event.getMember(), event.getGuild());
        return event.fromComponent() ? builder.fromComponent() : builder;
    }

    public static final class Builder {
        private final BotHook hook;
        private final BotMember member;
        private final BotGuild guild;
        private boolean ephemeral;
        private boolean fromComponent;
        private Runnable acknowledge;
        private Consumer<Modal> modals;

        private Builder(BotHook hook, BotMember member, BotGuild guild) {
            this.hook = hook;
            this.member = member;
            this.guild = guild;
        }

        /** Marks the copy as started by a component. See {@link BotInteraction#fromComponent}. */
        public Builder fromComponent() { this.fromComponent = true; return this; }

        /** Makes every follow-up from the handler visible only to the user who started the interaction. */
        public Builder ephemeral() { this.ephemeral = true; return this; }

        /**
         * What {@code deferReply} does. A component handler gives its {@code deferEdit}.
         *
         * <p>Leave this out when the caller already acknowledged the component. Then
         * {@code deferReply} stays the no-op that it has always been.
         */
        public Builder acknowledgeWith(Runnable acknowledge) {
            this.acknowledge = acknowledge;
            return this;
        }

        /**
         * What {@code replyModal} does. A component handler gives its {@code openModal}.
         *
         * <p>Leave this out when the interaction cannot open a modal. {@code replyModal} then
         * answers false, and the caller draws a screen instead.
         */
        public Builder modalsWith(Consumer<Modal> modals) {
            this.modals = modals;
            return this;
        }

        public BotInteraction build() {
            BotHook h = ephemeral ? new EphemeralHook(hook) : hook;
            return new SyntheticInteraction(h, member, guild, acknowledge, modals, fromComponent);
        }
    }

    public String getName() { return null; }

    public BotMember getMember() { return member; }
    public BotUser getUser() { return member == null ? null : member.getUser(); }
    public BotGuild getGuild() { return guild; }
    public BotChannel getChannel() { return () -> ""; }

    public BotOption getOption(String name) { return null; }

    public BotReplyAction deferReply() { return deferReply(true); }

    public BotReplyAction deferReply(boolean ephemeral) {
        acknowledge();
        return new NoOpBotReplyAction();
    }

    /**
     * Sends the card as a follow-up when the caller queues the answer.
     *
     * <p>The send waits for {@code queue}, so a {@code setEphemeral(true)} of the caller
     * still reaches the message. A copy built with {@link Builder#ephemeral()} stays private
     * in all cases.
     */
    public BotReplyAction reply(MessageEmbed embed) {
        acknowledge();
        return new BotReplyAction() {
            private boolean ephemeral;

            public BotReplyAction setEphemeral(boolean ephemeral) {
                this.ephemeral = ephemeral;
                return this;
            }

            public void queue() {
                BotHookAction action = hook.sendMessageEmbeds(embed);
                if (ephemeral) {
                    action = action.setEphemeral(true);
                }
                action.queue();
            }
        };
    }

    @Override
    public boolean replyModal(Modal modal) {
        if (modals == null || acknowledged) {
            return false;
        }
        acknowledged = true;
        modals.accept(modal);
        return true;
    }

    public BotHook getHook() { return hook; }

    public boolean isAcknowledged() { return acknowledge == null || acknowledged; }

    /** Answers the component once. A second call does nothing, as Discord requires. */
    private void acknowledge() {
        if (acknowledged) {
            return;
        }
        acknowledged = true;
        if (acknowledge != null) {
            acknowledge.run();
        }
    }

    /** Hook wrapper that flags every new follow-up message as ephemeral. */
    private record EphemeralHook(BotHook delegate) implements BotHook {
        public BotHookAction sendMessageEmbeds(MessageEmbed first, MessageEmbed... rest) {
            return delegate.sendMessageEmbeds(first, rest).setEphemeral(true);
        }
        public BotHookAction sendMessage(String message) {
            return delegate.sendMessage(message).setEphemeral(true);
        }
        public BotHookAction sendFiles(FileUpload... files) {
            return delegate.sendFiles(files).setEphemeral(true);
        }
        public BotHookAction editOriginalEmbeds(MessageEmbed... embeds) {
            return delegate.editOriginalEmbeds(embeds);
        }
        @Override
        public BotHookAction editOriginal(List<ActionRow> rows,
                                          MessageEmbed... embeds) {
            return delegate.editOriginal(rows, embeds);
        }
        @Override
        public BotV2Action sendComponents(ComponentView view) {
            return delegate.sendComponents(view).setEphemeral(true);
        }
        @Override
        public BotV2Action editComponents(ComponentView view) {
            return delegate.editComponents(view);
        }
        @Override
        public long maxFileSize() {
            return delegate.maxFileSize();
        }
    }
}
