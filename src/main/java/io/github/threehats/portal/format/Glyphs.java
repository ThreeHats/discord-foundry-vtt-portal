package io.github.threehats.portal.format;

/**
 * The glyphs that the bot's embeds use, and the one place to change them.
 *
 * The bot uses no pictographic emoji. It uses plain words for labels, and the monochrome
 * box-drawing and geometric glyphs below for meters and pips. These render in the message
 * font at text size, thus they match a character sheet and stay legible in every Discord
 * theme and on a screen reader.
 *
 * The game-icons.net set is in {@link Emojis}, as Discord application emojis. This class
 * keeps the Unicode glyphs that need no upload. Thus a meter and a pip still render when
 * the emoji set is absent.
 */
public final class Glyphs {

    private Glyphs() {}

    /** Filled and empty cells of the HP meter. */
    public static final String METER_FULL = "█";
    public static final String METER_EMPTY = "░";

    /** Used and open spell slots. */
    public static final String SLOT_OPEN = "⬤";
    public static final String SLOT_USED = "○";

    /** Marks a proficient skill or save. */
    public static final String PROFICIENT = "✦";

    /** Marks a prepared and an unprepared spell. */
    public static final String SPELL_PREPARED = "✦";
    public static final String SPELL_UNPREPARED = "◇";

    /**
     * Marks the combatant whose turn it is. {@link #TURN_IDLE} pads every other row to the
     * same width. Do not use "&gt; " here. Discord reads a leading "&gt; " as a blockquote and
     * indents the row.
     */
    public static final String TURN_CURRENT = "» ";
    public static final String TURN_IDLE = "  ";
}
