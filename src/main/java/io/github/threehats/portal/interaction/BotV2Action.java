package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.utils.FileUpload;

/**
 * A pending Components V2 message.
 *
 * <p>The type has no embed method on purpose. Discord refuses a message that holds both a
 * V2 component tree and an embed. A caller that holds this type cannot build that message.
 * Use {@link BotHookAction} for the embed path and {@link BotHook#sendComponents} for the
 * V2 path.
 */
public interface BotV2Action {

    /** Makes the message visible only to the user who started the interaction. */
    BotV2Action setEphemeral(boolean ephemeral);

    /** Attaches files to the message. A file display in the tree can point at one of them. */
    default BotV2Action addFiles(FileUpload... files) {
        return this;
    }

    void queue();

    /**
     * Wraps a plain hook action.
     *
     * <p>The fallback path of {@link BotHook} uses this method after it downgrades a V2
     * tree to text or to an embed.
     */
    static BotV2Action wrapping(BotHookAction action) {
        return new BotV2Action() {
            public BotV2Action setEphemeral(boolean ephemeral) {
                action.setEphemeral(ephemeral);
                return this;
            }

            public void queue() {
                action.queue();
            }
        };
    }
}
