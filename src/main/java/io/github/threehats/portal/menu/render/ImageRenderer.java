package io.github.threehats.portal.menu.render;

import io.github.threehats.portal.format.EmbedFactory;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.utils.FileUpload;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * An attached image.
 *
 * <p>Four relay operations answer with bytes, not with JSON. They are the two scene images,
 * the actor sheet image and the file download. The card attaches the bytes and points the
 * embed image at the attachment, so Discord shows the picture inside the card. A download
 * can be a file that is not a picture. The card then names the attachment and sets no image.
 */
public final class ImageRenderer {

    private ImageRenderer() {}

    /** The extensions that Discord shows as a picture inside an embed. */
    private static final Pattern PICTURE = Pattern.compile(".*\\.(png|jpe?g|gif|webp)$");

    /** The name that the attachment gets when the caller names none. */
    public static final String DEFAULT_NAME = "image.png";

    /**
     * Renders bytes as an attached image.
     *
     * @param bytes    the image data
     * @param filename the attachment name. The method adds an extension when it holds none
     * @param title    the heading of the card
     * @param uploadLimit the largest file that the guild accepts, in bytes. 0 or less means
     *                    the Discord default
     */
    public static RenderResult render(byte[] bytes, String filename, String title, long uploadLimit) {
        if (bytes == null || bytes.length == 0) {
            return StatusRenderer.failed(title == null ? "Image" : title,
                "The relay sent no image data.");
        }
        long limit = uploadLimit > 0 ? uploadLimit : Message.MAX_FILE_SIZE;
        if (bytes.length > limit) {
            return StatusRenderer.failed(title == null ? "Image" : title,
                "The file is " + (bytes.length / 1024) + " kB. This server accepts "
                    + (limit / 1024) + " kB.");
        }
        String name = safeName(filename);
        EmbedBuilder eb = EmbedFactory.base(
            EmbedLimits.trim(title == null ? name : title, EmbedLimits.MAX_TITLE),
            EmbedFactory.COLOR_NORMAL);
        if (PICTURE.matcher(name.toLowerCase(Locale.ROOT)).matches()) {
            eb.setImage("attachment://" + name);
        } else {
            EmbedLimits.description(eb, "The file is `" + name + "`.");
        }
        return RenderResult.withFile(EmbedLimits.seal(eb), FileUpload.fromData(bytes, name));
    }

    /** Makes an attachment name that Discord accepts. */
    public static String safeName(String filename) {
        if (filename == null || filename.isBlank()) {
            return DEFAULT_NAME;
        }
        String cleaned = filename.trim().replaceAll("[^A-Za-z0-9._-]", "_");
        if (cleaned.isBlank()) {
            return DEFAULT_NAME;
        }
        return cleaned.toLowerCase(Locale.ROOT).matches(".*\\.[a-z0-9]{2,5}$")
            ? cleaned : cleaned + ".png";
    }
}
