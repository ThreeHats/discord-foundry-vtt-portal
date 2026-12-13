package io.github.threehats.portal.commands;

import java.util.Arrays;
import java.util.Optional;

/**
 * A section of the {@code /sheet} select that {@link SheetSections} draws as a private card.
 * The overview and the character picker are not here, because the panel draws them.
 */
enum SheetSection {
    SKILLS("skills", "Skills"),
    SAVES("saves", "Saving throws"),
    STATUS("status", "Status and HP"),
    INVENTORY("inventory", "Inventory"),
    SPELLS("spells", "Spellbook"),
    FEATURES("features", "Features"),
    ACTIONS("actions", "Actions"),
    BONUS_ACTIONS("bonus", "Bonus actions"),
    REACTIONS("reactions", "Reactions"),
    BIO("bio", "Biography"),
    TRAITS("traits", "Traits and senses"),
    NOTES("notes", "Notes");

    /** The select option value, and the last part of the local action id. */
    final String value;
    final String label;

    SheetSection(String value, String label) {
        this.value = value;
        this.label = label;
    }

    static Optional<SheetSection> byValue(String value) {
        return Arrays.stream(values()).filter(section -> section.value.equals(value)).findFirst();
    }
}
