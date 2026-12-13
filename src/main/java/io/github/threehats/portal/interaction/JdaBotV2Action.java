package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.requests.restaction.WebhookMessageCreateAction;
import net.dv8tion.jda.api.requests.restaction.WebhookMessageEditAction;
import net.dv8tion.jda.api.utils.FileUpload;

/**
 * Sends or edits a Components V2 message through a JDA webhook action.
 *
 * <p>{@link JdaBotHook} sets the V2 flag and clears the embeds before it builds this
 * action. Therefore the class exposes only the options that stay legal on a V2 message.
 * An edit takes no ephemeral flag, because the original message already has one.
 */
public class JdaBotV2Action implements BotV2Action {

    private final WebhookMessageCreateAction<Message> create;
    private final WebhookMessageEditAction<Message> edit;

    public JdaBotV2Action(WebhookMessageCreateAction<Message> create) {
        this.create = create;
        this.edit = null;
    }

    public JdaBotV2Action(WebhookMessageEditAction<Message> edit) {
        this.create = null;
        this.edit = edit;
    }

    public BotV2Action setEphemeral(boolean ephemeral) {
        if (create != null) create.setEphemeral(ephemeral);
        return this;
    }

    @Override
    public BotV2Action addFiles(FileUpload... files) {
        if (files == null || files.length == 0) return this;
        if (create != null) create.addFiles(files);
        else edit.setFiles(java.util.List.of(files));
        return this;
    }

    public void queue() {
        if (create != null) create.queue();
        else edit.queue();
    }
}
