package io.github.threehats.portal.menu;

import io.github.threehats.portal.capability.CapabilityOverlay;
import io.github.threehats.portal.capability.OverlayLoader;
import io.github.threehats.portal.commands.HubNavigation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Proves that every label and group of the menus, and every embed title and field name, is in
 * sentence case, which is the style of Discord.
 *
 * <p>One list merges the controls of the hubs and the overlay entries. When the two use
 * different styles, the reader sees "Short Rest" and "Short rest" under each other and reads
 * two actions.
 *
 * <p>Sentence case: the first letter is a capital, and a later word has no capital unless it
 * is in {@link #PROPER}. A phrase after " / " starts again, as in "Damage / Heal".
 */
class LabelStyleTest {

    /** The words that keep their capitals inside a label. */
    static final Set<String> PROPER = Set.of("HP", "XP", "GM", "DC", "URL", "D&D", "NPC", "Foundry", "Discord");

    /** The field names that the dnd5e character sheet writes in title case. The sheet keeps them so. */
    static final Set<String> SHEET_HEADINGS = Set.of(
        "Ability Scores", "Spell Slots", "Death Saves", "Condition Immunities", "Personality Traits");

    private static final String COMMANDS = "io.github.threehats.portal.commands";

    /**
     * The literal first argument of {@code EmbedFactory.error}, {@code success} and {@code base}.
     * A call on a different receiver, such as {@code Button.success}, does not match.
     */
    private static final Pattern EMBED_TITLE = Pattern.compile(
        "(?:(?<![\\w.])|(?<=EmbedFactory\\.))(?:error|success|base)\\(\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    /** The literal second argument of an {@code addField} call, as in {@code addField(eb, "Game system", ...)}. */
    private static final Pattern FIELD_NAME = Pattern.compile(
        "\\baddField\\(\\s*\\w+\\s*,\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    @Test
    @DisplayName("the style rule accepts sentence case and refuses title case")
    void ruleItself() {
        assertTrue(sentenceCase("Short rest"));
        assertTrue(sentenceCase("Temp HP"));
        assertTrue(sentenceCase("Damage / Heal"));
        assertTrue(sentenceCase("Switch character…"));
        assertTrue(sentenceCase("Create a Foundry user"));
        assertFalse(sentenceCase("Short Rest"));
        assertFalse(sentenceCase("Start + Roll All"));
        assertFalse(sentenceCase("short rest"));
        assertFalse(sentenceCase("Am I concentrating?"));
    }

    @Test
    @DisplayName("every control that a hub declares has a sentence-case label and group")
    void localActions() throws Exception {
        List<LocalAction> actions = declared();
        assertFalse(actions.isEmpty(), "No hub declares a control. The class scan found nothing.");
        List<String> wrong = new ArrayList<>();
        for (LocalAction action : actions) {
            check(wrong, action.id() + " label", action.label());
            check(wrong, action.id() + " group", action.group());
        }
        assertEquals(List.of(), wrong, "Write these in sentence case, or add a proper noun to PROPER.");
    }

    @Test
    @DisplayName("every overlay entry has a sentence-case label and group")
    void overlayEntries() {
        List<String> wrong = new ArrayList<>();
        for (CapabilityOverlay entry : OverlayLoader.fromClasspath().entries().values()) {
            check(wrong, entry.id() + " label", entry.label());
            check(wrong, entry.id() + " group", entry.group());
        }
        assertEquals(List.of(), wrong, "Write these in sentence case, or add a proper noun to PROPER.");
    }

    @Test
    @DisplayName("every embed title in the main sources is in sentence case")
    void embedTitles() throws IOException {
        List<String> wrong = new ArrayList<>();
        assertTrue(scan(EMBED_TITLE, Set.of(), wrong) > 0, "The source scan found no embed title.");
        assertEquals(List.of(), wrong, "Write these in sentence case, or add a proper noun to PROPER.");
    }

    @Test
    @DisplayName("every literal embed field name in the main sources is in sentence case")
    void fieldNames() throws IOException {
        List<String> wrong = new ArrayList<>();
        assertTrue(scan(FIELD_NAME, SHEET_HEADINGS, wrong) > 0, "The source scan found no field name.");
        assertEquals(List.of(), wrong,
            "Write these in sentence case, or add a proper noun to PROPER, or a dnd5e sheet heading to SHEET_HEADINGS.");
    }

    /**
     * Checks group 1 of each match of {@code pattern} in the main sources, except the texts in
     * {@code allowed}, and returns the number of matches.
     */
    private static int scan(Pattern pattern, Set<String> allowed, List<String> wrong) throws IOException {
        int found = 0;
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                Matcher m = pattern.matcher(Files.readString(file));
                while (m.find()) {
                    found++;
                    if (!allowed.contains(m.group(1))) {
                        check(wrong, file.getFileName().toString(), m.group(1));
                    }
                }
            }
        }
        return found;
    }

    private static void check(List<String> wrong, String where, String text) {
        if (text != null && !text.isEmpty() && !sentenceCase(text)) {
            wrong.add(where + ": " + text);
        }
    }

    static boolean sentenceCase(String text) {
        for (String phrase : text.split(" / ")) {
            String[] words = phrase.trim().split("\\s+");
            if (words.length == 0 || words[0].isEmpty() || !Character.isUpperCase(words[0].charAt(0))) {
                return false;
            }
            for (int i = 0; i < words.length; i++) {
                String word = words[i].replaceAll("^[(\"']+|[)\"'.,:;?!…]+$", "");
                String rest = i == 0 ? word.substring(Math.min(1, word.length())) : word;
                if (!rest.equals(rest.toLowerCase()) && !PROPER.contains(word)) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * The {@code ACTIONS} list of every class in the commands package that implements
     * {@link HubNavigation.HubLocal}. A new hub joins the test with no edit here.
     */
    private static List<LocalAction> declared() throws Exception {
        // The test classes have a commands package too, thus the directory comes from the code
        // source of a main class and not from the class loader.
        File root = new File(HubNavigation.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        File dir = new File(root, COMMANDS.replace('.', File.separatorChar));
        List<LocalAction> out = new ArrayList<>();
        for (String name : classFiles(dir)) {
            Class<?> type = Class.forName(COMMANDS + "." + name, false, LabelStyleTest.class.getClassLoader());
            if (!HubNavigation.HubLocal.class.isAssignableFrom(type) || type.isInterface()) {
                continue;
            }
            Field field = type.getDeclaredField("ACTIONS");
            assertTrue(Modifier.isStatic(field.getModifiers()), type.getSimpleName() + ".ACTIONS is not static.");
            field.setAccessible(true);
            for (Object action : (List<?>) field.get(null)) {
                out.add((LocalAction) action);
            }
        }
        return out;
    }

    /** The simple names of the top-level classes in a class directory. */
    private static List<String> classFiles(File dir) {
        String[] files = dir.list((d, name) -> name.endsWith(".class") && !name.contains("$"));
        assertNotNull(files, dir + " is not a directory.");
        return Arrays.stream(files).map(name -> name.substring(0, name.length() - ".class".length())).toList();
    }
}
