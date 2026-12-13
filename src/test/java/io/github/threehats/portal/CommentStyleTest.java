package io.github.threehats.portal;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Keeps the comments of the main sources in one style.
 *
 * <p>A class comment says what the class owns, and it does not start with "This class". A
 * one-word label such as {@code // Helpers} tells the reader nothing that the code does not
 * tell. A label in a list of strings, such as a scope group, stays. A dashed divider such as
 * {@code // ---- reading} names the group of members below it, and one blank line comes after
 * it. One blank line separates two members.
 */
class CommentStyleTest {

    private static final Path MAIN = Path.of("src/main/java");
    private static final Path PORTAL = MAIN.resolve("io/github/threehats/portal");
    private static final List<Path> CLASS_COMMENT_PACKAGES = Stream.of("commands", "bot", "service", "sse", "relay", "config")
        .map(PORTAL::resolve).toList();

    private static final Pattern SECTION_COMMENT = Pattern.compile("(?m)^\\s*// [A-Z][a-z]*\\s*\\n(?!\\s*\")");
    private static final Pattern THIS_CLASS_OPENING = Pattern.compile("(?m)^/\\*\\*\\s*\\n \\* This class");
    private static final Pattern ETC = Pattern.compile("\\betc\\.");
    private static final Pattern DOUBLE_BLANK = Pattern.compile("\\n\\s*\\n\\s*\\n");
    private static final Pattern DIVIDER_SPACING = Pattern.compile("(?m)^[ \\t]*// -{3,} \\S.*\\n(?![ \\t]*\\n[ \\t]*[^\\s}])");
    private static final Pattern CLASS_COMMENT = Pattern.compile("(?m)^/\\*\\*");

    @Test
    void noSectionCommentsOrNarration() throws IOException {
        List<String> found = new ArrayList<>();
        for (Path file : sources(MAIN)) {
            String text = Files.readString(file);
            if (SECTION_COMMENT.matcher(text).find()) found.add(file + ": section comment");
            if (THIS_CLASS_OPENING.matcher(text).find()) found.add(file + ": \"This class\" opening");
            if (ETC.matcher(text).find()) found.add(file + ": \"etc.\"");
            if (DOUBLE_BLANK.matcher(text).find()) found.add(file + ": two blank lines");
            if (DIVIDER_SPACING.matcher(text).find()) found.add(file + ": divider without one blank line and a member after it");
        }
        assertEquals(List.of(), found);
    }

    @Test
    void everyClassOfTheCheckedPackagesHasAClassComment() throws IOException {
        List<String> missing = new ArrayList<>();
        for (Path pkg : CLASS_COMMENT_PACKAGES) {
            for (Path file : sources(pkg)) {
                if (!CLASS_COMMENT.matcher(Files.readString(file)).find()) missing.add(file.toString());
            }
        }
        assertEquals(List.of(), missing);
    }

    private static List<Path> sources(Path root) throws IOException {
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(p -> p.toString().endsWith(".java")).sorted().toList();
        }
    }
}
