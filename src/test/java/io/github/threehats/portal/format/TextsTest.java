package io.github.threehats.portal.format;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Keeps the words of the bot in one style: strict STE in error text, one arrow, one owner per state. */
class TextsTest {

    private static final Path MAIN = Path.of("src/main");

    /** A Java char literal, which can hold a quote that is not the start of a string. */
    private static final Pattern CHAR = Pattern.compile("'(?:[^'\\\\]|\\\\.)'");

    /** A string literal in Java or JSON source. */
    private static final Pattern LITERAL = Pattern.compile("\"((?:[^\"\\\\\\n]|\\\\.)*)\"");

    /** The phrases that no string in the bot may hold, with the reason. */
    private static final List<String[]> FORBIDDEN = List.of(
        new String[] {"Error: ", "the red bar already says error. The title names the problem"},
        new String[] {" -> ", "the menu path arrow is →"},
        new String[] {"Make sure", "strict STE: write \"Check that\""},
        new String[] {"Please", "strict STE: give the instruction"},
        new String[] {"A GM must connect", "only a server admin connects the relay. Use Texts.REPAIR_RELAY"},
        new String[] {"could not open the form here", "a control that cannot open its form leaves a button. Use LocalModals.askOrButton"},
        new String[] {"1.5.0", "the bot requires module 4.0.0. Name only that version"},
        new String[] {"You gave \\\"", "a refused value is echoed with Texts.gave"},
        new String[] {"The form got", "a refused value is echoed with Texts.gave"},
        new String[] {"• ", "a list item starts with \"- \", which Discord draws as a list"});

    @Test
    @DisplayName("no string in the main source holds a forbidden phrase or ends in three dots")
    void noForbiddenPhrase() throws IOException {
        List<String> wrong = new ArrayList<>();
        List<Path> files;
        try (Stream<Path> walk = Files.walk(MAIN)) {
            files = walk.filter(p -> p.toString().endsWith(".java") || p.toString().endsWith(".json")).toList();
        }
        assertFalse(files.isEmpty(), "The scan found no source under " + MAIN.toAbsolutePath());
        for (Path file : files) {
            List<String> lines = Files.readAllLines(file);
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i).strip();
                boolean comment = line.startsWith("*") || line.startsWith("/*") || line.startsWith("//");
                Matcher m = LITERAL.matcher(CHAR.matcher(lines.get(i)).replaceAll("''"));
                while (m.find()) {
                    for (String[] rule : FORBIDDEN) {
                        if (m.group(1).contains(rule[0])) {
                            wrong.add(MAIN.relativize(file) + ":" + (i + 1) + " \"" + rule[0] + "\": " + rule[1]);
                        }
                    }
                    if (!comment && m.group(1).endsWith("...")) {
                        wrong.add(MAIN.relativize(file) + ":" + (i + 1) + " \"...\": the ellipsis is …");
                    }
                }
            }
        }
        assertEquals(List.of(), wrong);
    }

    /**
     * A name other than "panel" for the screen of a command. A menu alone stays: the help text
     * says "buttons and menus", and there a menu is a select menu.
     */
    private static final Pattern NOT_PANEL =
        Pattern.compile("(?i)\\b(?:the|this|roll|whole) menu\\b|\\bmenu (?:again|expired|got)\\b|\\b(?:this|that) hub\\b");

    @Test
    @DisplayName("a string of the bot calls the screen of a command a panel")
    void panelNotMenu() throws IOException {
        List<String> wrong = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(MAIN)) {
            for (Path file : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
                List<String> lines = Files.readAllLines(file);
                for (int i = 0; i < lines.size(); i++) {
                    String line = lines.get(i).strip();
                    if (line.startsWith("*") || line.startsWith("/*") || line.startsWith("//")) {
                        continue;
                    }
                    Matcher m = LITERAL.matcher(CHAR.matcher(lines.get(i)).replaceAll("''"));
                    while (m.find()) {
                        String text = m.group(1);
                        if (NOT_PANEL.matcher(text).find()) {
                            wrong.add(MAIN.relativize(file) + ":" + (i + 1) + " \"" + text + "\"");
                        }
                    }
                }
            }
        }
        assertEquals(List.of(), wrong, "Write \"panel\" for the screen and \"form\" in a validation text");
    }

    /** A command name that is not inside backticks. A dash or a slash after the name makes a relay path. */
    private static final Pattern BARE_COMMAND =
        Pattern.compile("(?<!`)/(link|settings|sheet|encounter|party|world|chat|roll|do|help)\\b(?![-/])");

    /** A literal that holds only a path, such as a relay route or the field name of a help line. */
    private static final Pattern PATH_ONLY = Pattern.compile("/[\\w-]+");

    @Test
    @DisplayName("a command name in a string of the bot is inside backticks")
    void commandsInBackticks() throws IOException {
        List<String> wrong = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(MAIN)) {
            for (Path file : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
                List<String> lines = Files.readAllLines(file);
                for (int i = 0; i < lines.size(); i++) {
                    String line = lines.get(i).strip();
                    if (line.startsWith("*") || line.startsWith("/*") || line.startsWith("//")) {
                        continue;
                    }
                    Matcher m = LITERAL.matcher(CHAR.matcher(lines.get(i)).replaceAll("''"));
                    while (m.find()) {
                        String text = m.group(1);
                        if (!PATH_ONLY.matcher(text).matches() && BARE_COMMAND.matcher(text).find()) {
                            wrong.add(MAIN.relativize(file) + ":" + (i + 1) + " \"" + text + "\"");
                        }
                    }
                }
            }
        }
        assertEquals(List.of(), wrong, "Write a command in backticks, as `/link`");
    }

    @Test
    @DisplayName("one text answers a member with no character: Texts.noCharacter")
    void oneNoCharacterText() throws IOException {
        Pattern join = Pattern.compile("\"\\s*\\+\\s*\"");
        List<String> owners = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(MAIN)) {
            for (Path file : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
                String source = join.matcher(Files.readString(file)).replaceAll("");
                if (source.contains("does not know which one")) {
                    owners.add(file.getFileName().toString());
                }
            }
        }
        assertEquals(List.of(), owners);
    }

    @Test
    @DisplayName("the GM refusal lives in Texts alone")
    void oneGmRefusal() throws IOException {
        Pattern join = Pattern.compile("\"\\s*\\+\\s*\"");
        String refusal = "needs a link to a Foundry user with the Assistant GM or Game Master role";
        List<String> owners = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(MAIN)) {
            for (Path file : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
                if (join.matcher(Files.readString(file)).replaceAll("").contains(refusal)) {
                    owners.add(file.getFileName().toString());
                }
            }
        }
        assertEquals(List.of("Texts.java"), owners);
        assertTrue(Texts.notGm("Announce").startsWith("**Announce** needs a link"));
        assertTrue(Texts.notGm(null).startsWith("This needs a link"));
    }

    @Test
    @DisplayName("the no-link sentence lives in Texts alone")
    void oneNoLinkText() throws IOException {
        Pattern join = Pattern.compile("\"\\s*\\+\\s*\"");
        List<String> owners = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(MAIN)) {
            for (Path file : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
                if (join.matcher(Files.readString(file)).replaceAll("").contains("no link to a Foundry user in this world")) {
                    owners.add(file.getFileName().toString());
                }
            }
        }
        assertEquals(List.of("Texts.java"), owners);
        assertTrue(Texts.NO_LINK.startsWith(Texts.NO_LINK_HERE + " "));
    }

    @Test
    @DisplayName("the role-unknown and GM-link-ended refusals live in Texts alone")
    void oneLinkStateRefusal() throws IOException {
        Pattern join = Pattern.compile("\"\\s*\\+\\s*\"");
        List<String> phrases = List.of("cannot check your Foundry role", "A GM linked your Discord account");
        List<String> owners = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(MAIN)) {
            for (Path file : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
                String source = join.matcher(Files.readString(file)).replaceAll("");
                for (String phrase : phrases) {
                    if (source.contains(phrase)) {
                        owners.add(file.getFileName() + ": " + phrase);
                    }
                }
            }
        }
        assertEquals(phrases.stream().map(p -> "Texts.java: " + p).toList(), owners);
        assertEquals("The bot cannot check your Foundry role now. Try again in a moment.", Texts.roleUnknown(null));
        assertTrue(Texts.roleUnknown("Skill check").contains(", so **Skill check** cannot run. Try again"));
        assertTrue(Texts.gmLinkEnded(null).contains("Game Master role. Run `/link`"));
        assertTrue(Texts.gmLinkEnded("Skill check").contains("role, so **Skill check** cannot run. Run `/link`"));
    }

    @Test
    @DisplayName("the no-character text names the Foundry user when the bot knows it")
    void noCharacter() {
        assertTrue(Texts.noCharacter("Gamemaster").startsWith("Your Foundry user **Gamemaster** has no character."));
        assertTrue(Texts.noCharacter(null).startsWith("Your Foundry user has no character."));
        assertEquals("No character", EmbedFactory.noCharacter("Gamemaster").getTitle());
    }

    @Test
    @DisplayName("each text that tells an admin to connect the relay again says that the links go")
    void connectAgainRemovesTheLinks() {
        String fact = "A new connection removes every Foundry link of this server, and each member must link again.";
        assertTrue(Texts.REPAIR_RELAY.endsWith("approve every scope. " + fact), Texts.REPAIR_RELAY);
        assertTrue(Texts.KEY_BOUND.endsWith("Connect to relay. A new connection removes every Foundry link "
            + "of this server."), Texts.KEY_BOUND);
        assertTrue(Texts.KEY_BOUND.length() <= 300, "RelayText.reason shows no longer text");
        assertTrue(Texts.keyBound("Roll dice").endsWith("Connect to relay. " + fact), Texts.keyBound("Roll dice"));
    }

    @Test
    @DisplayName("the echo of a refused value is a code span that a backtick cannot end")
    void gave() {
        assertEquals("You gave `5.5`.", Texts.gave("5.5"));
        assertEquals("You gave `a b`.", Texts.gave("a `b`"));
    }
}
