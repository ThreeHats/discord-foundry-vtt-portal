package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Emojis;
import io.github.threehats.portal.format.FoundryHtml;
import io.github.threehats.portal.format.Markdown;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.format.Glyphs;
import io.github.threehats.portal.interaction.BotHook;
import io.github.threehats.portal.interaction.BotHookAction;
import io.github.threehats.portal.menu.render.EmbedLimits;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.service.ActorLookupService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.entities.MessageEmbed;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The cards of the {@code /sheet} sections. Each card reads the character of its panel, or
 * the active character of the reader for a command. Only the reader sees it.
 */
@ApplicationScoped
public class SheetSections {

    @Inject ActorLookupService actorLookup;

    /**
     * Sends the card of one section through the hook, as a private message.
     *
     * @param guild         the guild, with a world
     * @param discordUserId the reader
     * @param actorUuid     the character of the panel that holds the select, or null for the
     *                      active character of the reader. A panel stays on the screen after
     *                      the reader makes a different character active, and its select
     *                      must show the character of its panel
     */
    public void show(SheetSection section, GuildConfig guild, String discordUserId, String actorUuid,
                     BotHook hook) {
        JsonNode actor;
        if (actorUuid == null || actorUuid.isBlank()) {
            actor = actorLookup.getActorDetails(guild, discordUserId);
        } else {
            try {
                actor = actorLookup.getActorDetails(guild, discordUserId, actorUuid);
            } catch (RelayException e) {
                if (!ActorLookupService.isMissingActor(e)) throw e;
                hook.sendEphemeral(EmbedFactory.error(section.label,Texts.PANEL_CHARACTER_GONE));
                return;
            }
        }
        if (actor == null) {
            hook.sendEphemeral(actorLookup.noCharacter(guild, discordUserId));
            return;
        }
        BotHookAction send = hook.sendMessageEmbeds(embed(section, actor.path("data")));
        if (section == SheetSection.INVENTORY) {
            send = send.addComponents(ActionRow.of(Button.secondary(SheetHub.GIVE_CURRENCY, "Send currency")));
        }
        send.setEphemeral(true).queue();
    }

    /** The card of one section. */
    static MessageEmbed embed(SheetSection section, JsonNode data) {
        // The name comes from the world and goes into each title, which holds 256 characters.
        String name = EmbedLimits.trim(EmbedFactory.text(data.path("stats"), "name", "Character"), MAX_NAME);
        return switch (section) {
            case SKILLS -> skills(data, name);
            case SAVES -> saves(data, name);
            case STATUS -> status(data, name);
            case INVENTORY -> inventory(data, name);
            case SPELLS -> spellbook(data, name);
            case FEATURES -> features(data, name);
            case ACTIONS -> actions(data, name, "action", "Actions");
            case BONUS_ACTIONS -> actions(data, name, "bonus", "Bonus actions");
            case REACTIONS -> actions(data, name, "reaction", "Reactions");
            case BIO -> bio(data, name);
            case TRAITS -> traits(data, name);
            case NOTES -> notes(data, name);
        };
    }

    // ----------------------------------------------------------------- limits

    /** The length of a character name in a title. The longest title adds 17 characters. */
    static final int MAX_NAME = 200;

    /** The length of the name of one item, spell or feature in a row. */
    static final int MAX_ROW_NAME = 100;

    /**
     * The characters that the row groups of one card can fill. Discord accepts 6000. The
     * rest is room for the line that counts the hidden rows.
     */
    static final int BUDGET = 5800;

    /** The room that the count line of {@link #fit} needs. */
    private static final int COUNT_ROOM = 24;

    /**
     * The name of one item, cut to the row limit. A player gives the name, thus it gets the
     * Markdown escape.
     */
    private static String rowName(JsonNode item) {
        return Markdown.escape(EmbedFactory.text(item, "name", "?"), MAX_ROW_NAME);
    }

    /**
     * Joins rows, one on each line, into a text of {@code max} characters at most. When the
     * rows do not all fit, the last line gives the number of rows that are absent.
     */
    static String fit(List<String> rows, int max) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < rows.size(); i++) {
            String row = rows.get(i);
            // The last row needs no room for the count line.
            int reserve = i == rows.size() - 1 ? 0 : COUNT_ROOM;
            if (sb.length() + row.length() + 1 + reserve > max) {
                return sb.append("…and ").append(rows.size() - i).append(" more").toString();
            }
            sb.append(row).append("\n");
        }
        return sb.toString();
    }

    /**
     * Adds one field for each group of rows, and holds the card to the limits of Discord.
     *
     * <p>A character with many spells or items has more rows than one card holds. A group
     * with no room gets no field, and the last field gives the number of its rows.
     */
    private static void addGroups(EmbedBuilder eb, Map<String, List<String>> groups) {
        int hidden = 0;
        for (Map.Entry<String, List<String>> group : groups.entrySet()) {
            List<String> rows = group.getValue();
            if (rows.isEmpty()) continue;
            String title = EmbedLimits.trim(group.getKey(), MAX_ROW_NAME);
            int room = Math.min(EmbedLimits.MAX_FIELD_VALUE, BUDGET - eb.length() - title.length());
            // One field stays free for the count of the hidden rows.
            if (room < MAX_ROW_NAME || eb.getFields().size() >= EmbedLimits.MAX_FIELDS - 1) {
                hidden += rows.size();
                continue;
            }
            eb.addField(title, fit(rows, room), false);
        }
        if (hidden > 0) eb.addField("More", "…and " + hidden + " more rows", false);
    }

    // ----------------------------------------------------------------- skills

    private static final Map<String, String> SKILL_LABELS = Map.ofEntries(
        Map.entry("acr", "Acrobatics"),      Map.entry("ani", "Animal Handling"),
        Map.entry("arc", "Arcana"),           Map.entry("ath", "Athletics"),
        Map.entry("dec", "Deception"),        Map.entry("his", "History"),
        Map.entry("ins", "Insight"),          Map.entry("inv", "Investigation"),
        Map.entry("itm", "Intimidation"),     Map.entry("med", "Medicine"),
        Map.entry("nat", "Nature"),           Map.entry("per", "Persuasion"),
        Map.entry("prc", "Perception"),       Map.entry("prf", "Performance"),
        Map.entry("rel", "Religion"),         Map.entry("slt", "Sleight of Hand"),
        Map.entry("ste", "Stealth"),          Map.entry("sur", "Survival")
    );

    private static MessageEmbed skills(JsonNode data, String name) {
        EmbedBuilder eb = EmbedFactory.base(name + " — Skills", EmbedFactory.COLOR_NORMAL);
        // A world can add skills of its own, thus the list has no fixed length.
        List<String> rows = new ArrayList<>();
        data.path("skills").properties().forEach(entry -> {
            JsonNode skill  = entry.getValue();
            int total       = skill.path("total").asInt(0);
            int profVal     = skill.path("value").asInt(0);
            String label    = SKILL_LABELS.getOrDefault(entry.getKey(), entry.getKey());
            String profMark = profVal >= 2 ? "◆◆" : profVal == 1 ? "◆" : "◇";
            // The passive score is what the GM rolls against when the player does not roll.
            // An older world sends none, thus the column is absent and not zero.
            String passive  = skill.has("passive") && !skill.path("passive").isNull()
                ? "  passive " + skill.path("passive").asInt(0) : "";
            rows.add("**" + label + "** " + EmbedFactory.signed(total) + " " + profMark + passive);
        });
        eb.setDescription(fit(rows, EmbedLimits.MAX_DESCRIPTION));
        return eb.build();
    }

    // ------------------------------------------------------------------ saves

    private static MessageEmbed saves(JsonNode data, String name) {
        JsonNode abilities = data.path("abilities");
        String[] keys      = {"str", "dex", "con", "int", "wis", "cha"};
        String[] fullNames = {"Strength", "Dexterity", "Constitution", "Intelligence", "Wisdom", "Charisma"};

        EmbedBuilder eb = EmbedFactory.base(name + " — Saving throws", EmbedFactory.COLOR_NORMAL);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < keys.length; i++) {
            JsonNode ab        = abilities.path(keys[i]);
            int save           = ab.path("save").asInt(0);
            boolean proficient = ab.path("proficient").asInt(0) > 0;
            sb.append("**").append(fullNames[i]).append("** ").append(EmbedFactory.signed(save))
                .append(" ").append(proficient ? "◆" : "◇").append("\n");
        }
        eb.setDescription(sb.toString());
        return eb.build();
    }

    // ----------------------------------------------------------------- status

    private static MessageEmbed status(JsonNode data, String name) {
        JsonNode stats = data.path("stats");
        JsonNode hp    = stats.path("hp");
        int hpCur  = EmbedFactory.asInt(hp, "value", 0);
        int hpMax  = EmbedFactory.asInt(hp, "max", 0);
        int hpTemp = EmbedFactory.asInt(hp, "temp", 0);

        EmbedBuilder eb = EmbedFactory.base(name + " — Status", hpCur == 0 ? EmbedFactory.COLOR_DANGER : EmbedFactory.COLOR_NORMAL);
        EmbedFactory.setPortrait(eb, stats);
        EmbedFactory.addField(eb, "HP", EmbedFactory.hpBar(hpCur, hpMax) + (hpTemp > 0 ? "\n**Temp:** " + hpTemp : ""), false);

        JsonNode conditions = data.path("conditions");
        if (conditions.isArray() && conditions.size() > 0) {
            StringBuilder conds = new StringBuilder();
            for (JsonNode cond : conditions) {
                conds.append(Markdown.escape(EmbedFactory.text(cond, "name", "?"))).append("\n");
            }
            EmbedFactory.addField(eb, "Conditions", conds.toString(), false);
        }

        JsonNode concentration = data.path("concentration");
        if (concentration.path("active").asBoolean(false)) {
            EmbedFactory.addField(eb, "Concentration", EmbedFactory.text(concentration, "name", "Spell"), false);
        }

        EmbedFactory.addField(eb, "Resources", resources(data.path("resources")), false);
        return EmbedLimits.seal(eb);
    }

    /**
     * The resource meters of the character, one for each that the player set up.
     *
     * <p>dnd5e gives every character three resource slots. Most stay empty. A slot with no
     * maximum is therefore absent from the list, and not shown as zero.
     */
    static String resources(JsonNode node) {
        if (node == null || !node.isObject()) return "";
        StringBuilder sb = new StringBuilder();
        node.properties().forEach(entry -> {
            JsonNode res = entry.getValue();
            int max = EmbedFactory.asInt(res, "max", 0);
            if (max <= 0) return;
            String label = EmbedFactory.text(res, "label", "");
            if (label.isBlank()) label = capitalize(entry.getKey());
            String recovery = res.path("sr").asBoolean(false) ? " (short rest)"
                            : res.path("lr").asBoolean(false) ? " (long rest)" : "";
            sb.append("**").append(label).append("** ")
              .append(EmbedFactory.asInt(res, "value", 0)).append("/").append(max)
              .append(recovery).append("\n");
        });
        return sb.toString();
    }

    // -------------------------------------------------------------- inventory

    /** The coins of dnd5e, richest first. */
    private static final String[] COINS = {"pp", "gp", "ep", "sp", "cp"};

    private static MessageEmbed inventory(JsonNode data, String name) {
        JsonNode items = data.path("items");
        JsonNode stats = data.path("stats");
        EmbedBuilder eb = EmbedFactory.base(name + " — Inventory", EmbedFactory.COLOR_NORMAL);
        // The carried weight leads the list, because it decides what the character can add
        // to it. The purse follows, because a shop is the next stop after the list.
        boolean empty = !items.isArray() || items.isEmpty();
        StringBuilder head = new StringBuilder(encumbrance(stats.path("encumbrance")));
        if (empty) {
            if (!head.isEmpty()) head.append("\n");
            head.append("The inventory is empty.");
        }
        if (!head.isEmpty()) eb.setDescription(head.toString());
        EmbedFactory.addField(eb, "Currency", currency(stats.path("currency")), false);
        if (empty) return eb.build();
        Map<String, List<String>> byType = new LinkedHashMap<>();
        for (JsonNode item : items) {
            String type = EmbedFactory.text(item, "type", "other");
            String itemName = rowName(item);
            int qty = EmbedFactory.asInt(item.path("system"), "quantity", 1);
            String rarity = EmbedFactory.text(item.path("system"), "rarity", "");
            String icon = Emojis.item(type);
            // An embed field name does not render a custom emoji reliably, thus the icon
            // leads the row.
            byType.computeIfAbsent(capitalize(type), t -> new ArrayList<>())
                .add((icon.isEmpty() ? "-" : icon) + " " + Emojis.prefix("rarity", rarity)
                    + (qty > 1 ? qty + "x " : "") + itemName);
        }
        addGroups(eb, byType);
        return eb.build();
    }

    /**
     * The carried weight against the limit of the character.
     *
     * <p>A world can switch encumbrance off, and then the limit is zero. The line is absent
     * in that case, because "0/0" reads as a full pack.
     */
    static String encumbrance(JsonNode node) {
        int max = EmbedFactory.asInt(node, "max", 0);
        if (max <= 0) return "";
        return "Weight **" + EmbedFactory.asInt(node, "value", 0) + "**/" + max;
    }

    /**
     * The purse, richest coin first.
     *
     * <p>A coin that the character does not carry is absent. A purse of 12 gold therefore
     * reads as one entry, not as five.
     */
    static String currency(JsonNode node) {
        if (node == null || !node.isObject()) return "";
        StringBuilder sb = new StringBuilder();
        for (String coin : COINS) {
            int amount = EmbedFactory.asInt(node, coin, 0);
            if (amount <= 0) continue;
            if (!sb.isEmpty()) sb.append("   ");
            sb.append(Emojis.prefix("currency", coin)).append("**").append(amount).append("** ")
              .append(coin.toUpperCase());
        }
        return sb.toString();
    }

    // -------------------------------------------------------------- spellbook

    private static final String[] LEVEL_NAMES = {"Cantrips", "1st Level", "2nd Level", "3rd Level",
        "4th Level", "5th Level", "6th Level", "7th Level", "8th Level", "9th Level"};

    private static MessageEmbed spellbook(JsonNode data, String name) {
        EmbedBuilder eb = EmbedFactory.base(name + " — Spellbook", EmbedFactory.COLOR_NORMAL);
        TreeMap<Integer, List<String>> byLevel = new TreeMap<>();
        for (JsonNode item : data.path("spells")) {
            JsonNode sys = item.path("system");
            int level = EmbedFactory.asInt(sys, "level", 0);
            String spellName = rowName(item);
            boolean prepared = sys.path("preparation").path("prepared").asBoolean(false);
            String school = EmbedFactory.text(sys, "school", "");
            byLevel.computeIfAbsent(level, l -> new ArrayList<>())
                .add((prepared ? Glyphs.SPELL_PREPARED : Glyphs.SPELL_UNPREPARED) + " "
                    + Emojis.prefix("school", school) + spellName);
        }
        if (byLevel.isEmpty()) {
            eb.setDescription("This character has no spells.");
        } else {
            Map<String, List<String>> groups = new LinkedHashMap<>();
            byLevel.forEach((level, rows) -> groups.put(
                level >= 0 && level < LEVEL_NAMES.length ? LEVEL_NAMES[level] : "Level " + level, rows));
            addGroups(eb, groups);
        }
        return eb.build();
    }

    // --------------------------------------------------------------- features

    private static MessageEmbed features(JsonNode data, String name) {
        EmbedBuilder eb = EmbedFactory.base(name + " — Features", EmbedFactory.COLOR_NORMAL);
        List<String> rows = new ArrayList<>();
        // The relay sends the class, the subclass, the background and the feats. The dnd5e
        // sheet lists all four under Features, thus the bot lists all four as well.
        for (JsonNode item : data.path("features")) {
            JsonNode uses = item.path("system").path("uses");
            int maxUses = EmbedFactory.asInt(uses, "max", 0);
            int curUses = EmbedFactory.asInt(uses, "value", 0);
            rows.add("- **" + rowName(item) + "**"
                + (maxUses > 0 ? " (" + curUses + "/" + maxUses + ")" : ""));
        }
        eb.setDescription(rows.isEmpty() ? "This character has no features."
            : fit(rows, EmbedLimits.MAX_DESCRIPTION));
        return eb.build();
    }

    // ---------------------------------------------------------------- actions

    /**
     * What the character can do at one activation cost. dnd5e names the three costs
     * "action", "bonus" and "reaction".
     */
    private static MessageEmbed actions(JsonNode data, String name, String activationType, String title) {
        EmbedBuilder eb = EmbedFactory.base(name + " — " + title, EmbedFactory.COLOR_NORMAL);
        List<String> weapons  = new ArrayList<>();
        List<String> items    = new ArrayList<>();
        List<String> features = new ArrayList<>();
        List<String> spells   = new ArrayList<>();

        for (JsonNode item : data.path("items")) {
            if (!hasActivationType(item, activationType)) continue;
            List<String> list = "weapon".equals(EmbedFactory.text(item, "type", "")) ? weapons : items;
            list.add("- " + rowName(item));
        }
        for (JsonNode item : data.path("features")) {
            if (!hasActivationType(item, activationType)) continue;
            features.add("- " + rowName(item));
        }
        for (JsonNode item : data.path("spells")) {
            if (!hasActivationType(item, activationType)) continue;
            spells.add("- " + rowName(item));
        }

        Map<String, List<String>> groups = new LinkedHashMap<>();
        groups.put("Weapons", weapons);
        groups.put("Items", items);
        groups.put("Features", features);
        groups.put("Spells", spells);
        addGroups(eb, groups);

        if (weapons.size() + items.size() + features.size() + spells.size() == 0)
            eb.setDescription("No " + title.toLowerCase() + " available.");
        return eb.build();
    }

    static boolean hasActivationType(JsonNode item, String activationType) {
        // dnd5e v4+: activation cost is in system.activities.{id}.activation.type
        JsonNode activities = item.path("system").path("activities");
        if (activities.isObject() && !activities.isEmpty()) {
            for (JsonNode activity : activities) {
                if (activationType.equals(activity.path("activation").path("type").asText(""))) {
                    return true;
                }
            }
            return false;
        }
        // dnd5e v3 and earlier: system.activation.type
        return activationType.equals(item.path("system").path("activation").path("type").asText(""));
    }

    // -------------------------------------------------------------------- bio

    private static MessageEmbed bio(JsonNode data, String name) {
        JsonNode details = data.path("details");
        EmbedBuilder eb = EmbedFactory.base(name + " — Biography", EmbedFactory.COLOR_NORMAL);
        EmbedFactory.addField(eb, "Alignment", detail(details, "alignment"), true);
        EmbedFactory.addField(eb, "Gender", detail(details, "gender"), true);
        EmbedFactory.addField(eb, "Age", detail(details, "age"), true);
        EmbedFactory.addField(eb, "Height", detail(details, "height"), true);
        EmbedFactory.addField(eb, "Weight", detail(details, "weight"), true);
        EmbedFactory.addField(eb, "Eyes", detail(details, "eyes"), true);
        EmbedFactory.addField(eb, "Skin", detail(details, "skin"), true);
        EmbedFactory.addField(eb, "Hair", detail(details, "hair"), true);
        EmbedFactory.addField(eb, "Faith", detail(details, "faith"), true);

        // The four personality entries of dnd5e, and the two that a module can add. Each
        // one is empty for most characters, thus a blank entry gets no heading. The limit
        // keeps the whole embed under the size that Discord accepts.
        EmbedFactory.addField(eb, "Personality Traits", plain(details, "trait", 400), false);
        EmbedFactory.addField(eb, "Ideals",             plain(details, "ideal", 400), false);
        EmbedFactory.addField(eb, "Bonds",              plain(details, "bond", 400), false);
        EmbedFactory.addField(eb, "Flaws",              plain(details, "flaw", 400), false);
        EmbedFactory.addField(eb, "Goals",              plain(details, "goals", 400), false);
        EmbedFactory.addField(eb, "Journal",            plain(details, "journal", 400), false);
        EmbedFactory.addField(eb, "Biography",          plain(details, "biography", 1024), false);
        return EmbedLimits.seal(eb);
    }

    /** One short detail of the biography, cut so that the nine details leave room for the texts. */
    private static String detail(JsonNode details, String field) {
        return EmbedLimits.trim(EmbedFactory.text(details, field, "—"), MAX_ROW_NAME);
    }

    /**
     * One text entry as Discord markdown, cut to {@code max} characters. Foundry stores these
     * entries as HTML, with entities and one element for each paragraph.
     */
    static String plain(JsonNode node, String field, int max) {
        return FoundryHtml.toMarkdown(EmbedFactory.text(node, field, ""), max);
    }

    // ----------------------------------------------------------------- traits

    /**
     * The languages, the senses, the damage traits and the proficiencies.
     *
     * <p>The relay sends these five readings in one block, thus one section shows all of them
     * and the reader makes no choice about which one to open.
     *
     * <p>A world on an older module sends none of these fields. The section then says so,
     * because an empty card reads as a character with no language and no proficiency.
     */
    private static MessageEmbed traits(JsonNode data, String name) {
        JsonNode stats = data.path("stats");
        EmbedBuilder eb = EmbedFactory.base(name + " — Traits", EmbedFactory.COLOR_NORMAL);
        // The field is added only when it holds a value, thus the count says whether the
        // world sent any trait at all.
        EmbedFactory.addField(eb, "Languages", trait(stats.path("languages")), false);
        EmbedFactory.addField(eb, "Senses", senses(stats.path("senses")), false);
        EmbedFactory.addField(eb, "Resistances", trait(stats.path("damageResistances")), true);
        EmbedFactory.addField(eb, "Immunities", trait(stats.path("damageImmunities")), true);
        EmbedFactory.addField(eb, "Vulnerabilities", trait(stats.path("damageVulnerabilities")), true);
        EmbedFactory.addField(eb, "Condition Immunities", trait(stats.path("conditionImmunities")), true);
        EmbedFactory.addField(eb, "Armor", trait(stats.path("armorProficiencies")), true);
        EmbedFactory.addField(eb, "Weapons", trait(stats.path("weaponProficiencies")), true);
        EmbedFactory.addField(eb, "Tools", trait(stats.path("toolProficiencies")), true);
        if (eb.getFields().isEmpty()) {
            eb.setDescription("This world sends no trait data. A GM must update the Foundry REST API "
                + "module to 4.0.0 or later.");
        }
        return EmbedLimits.seal(eb);
    }

    /**
     * The length of one trait list. The card holds eight lists of this length. With longer
     * lists, Discord refuses the card, and the last lists must go away with no notice.
     */
    static final int MAX_TRAIT_TEXT = 600;

    /** One trait array as a comma list, cut to the length that lets each list show. */
    private static String trait(JsonNode array) {
        return EmbedLimits.trim(list(array), MAX_TRAIT_TEXT);
    }

    /** One array as a comma list, or an empty text when the array holds nothing. */
    static String list(JsonNode array) {
        if (array == null || !array.isArray() || array.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (JsonNode item : array) {
            String text = item.asText("").trim();
            if (text.isEmpty()) continue;
            if (sb.length() > 0) sb.append(", ");
            sb.append(text);
        }
        return sb.toString();
    }

    /** The senses of dnd5e, in the order that the line shows them. A list keeps that order. */
    private static final List<Map.Entry<String, String>> SENSE_LABELS = List.of(
        Map.entry("darkvision", "Darkvision"),
        Map.entry("blindsight", "Blindsight"),
        Map.entry("tremorsense", "Tremorsense"),
        Map.entry("truesight", "Truesight"));

    /**
     * The senses that the character has, with their range.
     *
     * <p>A sense of zero is a sense that the character does not have, thus the line holds the
     * named senses alone. The units come from the world, which can run in metres.
     */
    static String senses(JsonNode senses) {
        if (senses == null || !senses.isObject()) return "";
        String units = EmbedFactory.text(senses, "units", "ft");
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> sense : SENSE_LABELS) {
            int range = EmbedFactory.asInt(senses, sense.getKey(), 0);
            if (range <= 0) continue;
            if (sb.length() > 0) sb.append(", ");
            sb.append(sense.getValue()).append(" ").append(range).append(" ").append(units);
        }
        String special = EmbedFactory.text(senses, "special", "");
        if (!special.isBlank()) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(special.trim());
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ notes

    private static MessageEmbed notes(JsonNode data, String name) {
        // The notes have no length limit in Foundry. The conversion cuts them to the 4096
        // characters of a description. Foundry stores cleared notes as an empty text or as
        // an empty paragraph, and a card with a title only reads as a fault.
        String notes = FoundryHtml.toDescription(EmbedFactory.text(data.path("details"), "notes", ""));
        EmbedBuilder eb = EmbedFactory.base(name + " — Notes", EmbedFactory.COLOR_NORMAL);
        eb.setDescription(notes.isBlank() ? "No notes." : notes);
        return eb.build();
    }

    private static String capitalize(String s) {
        if (s == null || s.isEmpty()) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
