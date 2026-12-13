package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.entities.MessageEmbed;

import java.util.List;

public interface BotModalInteraction {
    /** The customId of the modal. It mirrors the button or the select that opened it. */
    String getModalId();

    /**
     * The value that the user gave in a modal field, or null if absent.
     *
     * <p>For a select menu the method gives the first picked value. Use {@link #getValues}
     * to read every value of a multi select.
     */
    String getValue(String fieldId);

    /**
     * Every value that the user picked in a modal field.
     *
     * <p>The list is empty when the field is absent or holds no value. A text field gives
     * a list of one entry. Build the field with {@code Modals.multiSelect} to let the user
     * pick more than one.
     */
    default List<String> getValues(String fieldId) {
        String value = getValue(fieldId);
        return value == null || value.isEmpty() ? List.of() : List.of(value);
    }

    /**
     * The files that the user attached in a file field.
     *
     * <p>The list is empty when the field is absent or holds no file.
     */
    default List<AttachmentInput.Attachment> getAttachments(String fieldId) {
        return List.of();
    }

    /**
     * Reads a Yes or No field that {@code Modals.bool} built.
     *
     * <p>The Yes option sends the text "true". Every other answer, and an absent field,
     * gives false.
     */
    default boolean getBoolean(String fieldId) {
        return "true".equalsIgnoreCase(getValue(fieldId));
    }

    BotMember getMember();
    BotGuild getGuild();
    void deferEdit();

    /**
     * Acknowledges the submit and promises a new message.
     *
     * <p>Discord takes an edit answer only for a modal that a component opened. A modal that
     * a slash command opened has no panel behind it, so its handler acknowledges here and
     * then writes the answer with {@code getHook().editOriginal...}.
     *
     * <p>The default falls back to {@link #deferEdit}, which is correct for every
     * implementation that has a panel behind it.
     */
    default void deferReply(boolean ephemeral) {
        deferEdit();
    }

    BotHook getHook();

    /**
     * True when the interaction has its first answer: a defer, a modal or a reply.
     *
     * <p>Discord holds a hook message until the first answer exists. The default is true,
     * for an implementation that has no such rule.
     */
    default boolean isAcknowledged() { return true; }

    /**
     * Gives one card that only the user sees as the first answer. Use it only when
     * {@link #isAcknowledged} is false. After the first answer, use the hook.
     */
    default void replyEphemeral(MessageEmbed embed) { getHook().sendEphemeral(embed); }

    default BotUser getUser() {
        BotMember m = getMember();
        return m == null ? null : m.getUser();
    }
}
