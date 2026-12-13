package io.github.threehats.portal.menu.render;

import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.utils.FileUpload;

import java.util.List;

/**
 * What a renderer gives back.
 *
 * <p>The result uses embeds, not a Components V2 tree. Discord refuses a message that holds
 * both, and a result goes out as its own message next to the panel. The panel keeps the V2
 * tree, and the result keeps the embed limits that this package applies.
 *
 * @param embeds the embeds of the message, at most 10
 * @param rows   the component rows, at most 5. A paged list carries its page buttons here
 * @param files  the attachments. Only the image and the file renderers fill this list
 */
public record RenderResult(List<MessageEmbed> embeds, List<ActionRow> rows, List<FileUpload> files) {

    public RenderResult {
        embeds = embeds == null ? List.of() : List.copyOf(embeds);
        rows = rows == null ? List.of() : List.copyOf(rows);
        files = files == null ? List.of() : List.copyOf(files);
    }

    /** One embed and no controls. */
    public static RenderResult of(MessageEmbed embed) {
        return new RenderResult(List.of(embed), List.of(), List.of());
    }

    /** One embed with its controls. */
    public static RenderResult of(MessageEmbed embed, List<ActionRow> rows) {
        return new RenderResult(List.of(embed), rows, List.of());
    }

    /** One embed with an attached file. */
    public static RenderResult withFile(MessageEmbed embed, FileUpload file) {
        return new RenderResult(List.of(embed), List.of(), List.of(file));
    }

    /** The embeds as an array, for the send methods of the hook. */
    public MessageEmbed[] embedArray() {
        return embeds.toArray(new MessageEmbed[0]);
    }

    /** The files as an array, for the send methods of the hook. */
    public FileUpload[] fileArray() {
        return files.toArray(new FileUpload[0]);
    }
}
