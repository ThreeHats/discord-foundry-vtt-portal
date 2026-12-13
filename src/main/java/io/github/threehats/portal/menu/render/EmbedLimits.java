package io.github.threehats.portal.menu.render;

import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.entities.MessageEmbed;

/**
 * The Discord embed limits, and the one place that applies them.
 *
 * <p>Discord refuses an embed above a limit, and JDA throws for it. A renderer that sets
 * its text through {@link #title}, {@link #description}, {@link #addField} and {@link #seal}
 * stays under each limit. The class does not guard a text that a renderer sets on the
 * builder directly.
 */
public final class EmbedLimits {

    private EmbedLimits() {}

    /** The number of fields in one embed. */
    public static final int MAX_FIELDS = MessageEmbed.MAX_FIELD_AMOUNT;

    /** The length of one field value. */
    public static final int MAX_FIELD_VALUE = MessageEmbed.VALUE_MAX_LENGTH;

    /** The length of one field name. */
    public static final int MAX_FIELD_NAME = MessageEmbed.TITLE_MAX_LENGTH;

    /** The length of the description. */
    public static final int MAX_DESCRIPTION = MessageEmbed.DESCRIPTION_MAX_LENGTH;

    /** The length of the title. */
    public static final int MAX_TITLE = MessageEmbed.TITLE_MAX_LENGTH;

    /** The length of the footer. */
    public static final int MAX_FOOTER = MessageEmbed.TEXT_MAX_LENGTH;

    /** The sum of every text part of one embed. */
    public static final int MAX_TOTAL = MessageEmbed.EMBED_MAX_LENGTH_BOT;

    /** The mark that a cut piece of text ends with. */
    public static final String ELLIPSIS = "…";

    /** Cuts text to a length and marks the cut. A null text gives an empty string. */
    public static String trim(String text, int max) {
        if (text == null) {
            return "";
        }
        if (text.length() <= max) {
            return text;
        }
        return text.substring(0, Math.max(0, max - 1)) + ELLIPSIS;
    }

    /** The number of characters that the embed holds now. */
    public static int length(EmbedBuilder builder) {
        return builder.length();
    }

    /** How many characters the embed still has room for. */
    public static int room(EmbedBuilder builder) {
        return MAX_TOTAL - builder.length();
    }

    /** Sets a title and cuts it to the limit. A null or blank text gives an embed with no title. */
    public static EmbedBuilder title(EmbedBuilder builder, String text) {
        return builder.setTitle(text == null || text.isBlank() ? null : trim(text.strip(), MAX_TITLE));
    }

    /** Sets a footer and cuts it to the limit. A null or blank text gives no footer. */
    public static EmbedBuilder footer(EmbedBuilder builder, String text) {
        return builder.setFooter(text == null || text.isBlank() ? null : trim(text, MAX_FOOTER));
    }

    /** Sets a description and cuts it to the limit. */
    public static EmbedBuilder description(EmbedBuilder builder, String text) {
        return builder.setDescription(trim(text, MAX_DESCRIPTION));
    }

    /**
     * Adds one field, and refuses it when the embed has no room.
     *
     * <p>The value gets cut to {@value #MAX_FIELD_VALUE} characters first. The method then
     * checks the field count and the total. A refusal is the signal to start a new page.
     *
     * @return true when the field went in
     */
    public static boolean addField(EmbedBuilder builder, String name, String value, boolean inline) {
        if (value == null || value.isBlank()) {
            return true;
        }
        if (builder.getFields().size() >= MAX_FIELDS) {
            return false;
        }
        String safeName = trim(name, MAX_FIELD_NAME);
        String safeValue = trim(value, MAX_FIELD_VALUE);
        if (safeName.length() + safeValue.length() > room(builder)) {
            return false;
        }
        builder.addField(safeName, safeValue, inline);
        return true;
    }

    /**
     * Builds the embed and drops trailing fields until Discord accepts it.
     *
     * <p>The method is the last guard. A caller that uses {@link #addField} never reaches
     * the drop, because that method refuses the field first.
     */
    public static MessageEmbed seal(EmbedBuilder builder) {
        while (!builder.isValidLength() && !builder.getFields().isEmpty()) {
            builder.getFields().remove(builder.getFields().size() - 1);
        }
        return builder.build();
    }
}
