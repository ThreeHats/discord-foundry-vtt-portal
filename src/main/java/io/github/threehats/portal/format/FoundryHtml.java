package io.github.threehats.portal.format;

import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.MessageEmbed;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns the HTML of a Foundry chat message into Discord markdown.
 *
 * Foundry sends chat content as an HTML fragment. A player message is one paragraph, but a
 * system such as dnd5e sends a full chat card: a header with an icon, a name, a type, and a
 * collapsible body. Discord shows no HTML, thus the raw markup reaches the reader as noise.
 * This class removes the markup and keeps the meaning.
 *
 * The parser is a small hand-rolled scanner. It accepts broken markup, because Foundry
 * modules produce it. An unclosed tag, an unknown tag and a stray angle bracket are all safe.
 * The tree has a depth limit, because the writer uses one group of stack frames for each
 * level. The tree also has a limit on the number of its nodes, which holds its memory. If the scanner fails, the class falls back to a tag-stripped, entity-decoded plain
 * text. The class never returns HTML.
 *
 * The class knows the dnd5e chat-card shape and gives it a heading line plus a body. Every
 * other shape goes through the general rules.
 *
 * Foundry marks the GM notes of a text with the class {@code secret}, and shows such a block
 * only to an owner until the GM gives it the class {@code revealed}. The relay sends the
 * block to each user who can read the text. Thus the class drops an unrevealed block, but
 * for a caller that asks to keep it.
 */
public final class FoundryHtml {

    private FoundryHtml() {}

    /** The Discord limit for an embed description, which is 4096 characters. */
    public static final int DESCRIPTION_LIMIT = MessageEmbed.DESCRIPTION_MAX_LENGTH;

    /** The Discord limit for an embed field value, which is 1024 characters. */
    public static final int FIELD_LIMIT = MessageEmbed.VALUE_MAX_LENGTH;

    /** The Discord limit for a plain message body, which is 2000 characters. */
    public static final int MESSAGE_LIMIT = Message.MAX_CONTENT_LENGTH;

    /**
     * The longest input that the parser reads. Foundry has no limit on chat content, and the
     * parser uses memory in proportion to the input, thus the input needs a limit. The limit
     * is far above the largest result, because markup, an image that is stored in the text
     * and a secret block give the reader no text. The limit on the text that the reader gets
     * is {@link #MAX_OUTPUT}, and the limit on the tree is {@link #MAX_NODES}.
     */
    static final int MAX_INPUT = 1_000_000;

    /**
     * The most nodes that the tree holds. Each tag and each text between two tags is one
     * node of about 120 bytes, and the tree is complete before the writer starts. Without
     * this limit, an input of short tags at {@link #MAX_INPUT} holds about 50 MB. With it,
     * the tree holds about 6 MB. The reader stops at the limit, and the result ends as a cut
     * text does. A real journal page has some thousand nodes at most.
     */
    static final int MAX_NODES = 50_000;

    /**
     * The deepest level of the tree. The content of an element at this level goes into its
     * parent, in the same sequence. A real chat card has fewer than 20 levels. The writer
     * copies the text of a list item or of a quote one time for each level, thus the limit
     * also holds the time.
     */
    static final int MAX_DEPTH = 40;

    /**
     * The most characters that one writer takes. The largest result is the embed description.
     * The steps after the writer make the text shorter: a document link such as
     * {@code @UUID[Compendium.dnd5e.items.Item.tfDxZIKDpOkz6pbx]{Rope}} is about ten times as
     * long as its label. Thus the writer takes ten times the largest result. The text after
     * this length has no reader.
     */
    static final int MAX_OUTPUT = 10 * DESCRIPTION_LIMIT;

    /** The deepest list level that moves to the right. A deeper level keeps this indent. */
    static final int MAX_INDENT_LEVELS = 5;

    // Public API

    /** Converts chat HTML into Discord markdown. Returns an empty string for empty input. */
    public static String toMarkdown(String html) {
        return toMarkdown(html, false);
    }

    private static String toMarkdown(String html, boolean keepSecrets) {
        if (html == null || html.isBlank()) return "";
        boolean cut = html.length() > MAX_INPUT;
        return convert(cut ? head(html) : html, keepSecrets, cut);
    }

    /**
     * Takes the first {@link #MAX_INPUT} characters. The cut goes back to the start of a tag
     * that it would break, thus no half of a tag reaches the reader as text.
     */
    private static String head(String html) {
        int end = wholeCharacters(html, MAX_INPUT);
        int open = html.lastIndexOf('<', end - 1);
        if (open > html.lastIndexOf('>', end - 1)) end = open;
        return html.substring(0, end);
    }

    /** Converts input of any length. */
    static String convert(String html) {
        return convert(html, false, false);
    }

    /**
     * @param cut true when the input is only the first part of the text. The result then ends
     *            with an ellipsis, as it does when the writer stops at {@link #MAX_OUTPUT}.
     */
    private static String convert(String html, boolean keepSecrets, boolean cut) {
        String source = html.replace(OPEN_MARK, '<').replace(CLOSE_MARK, '>');
        String result;
        try {
            Out out = new Out();
            Tree tree = parse(source, keepSecrets);
            renderChildren(tree.root, out);
            result = out.value();
            cut |= tree.full || out.stopped();
        } catch (RuntimeException | StackOverflowError e) {
            // The depth limit of the tree prevents the overflow. This is the second guard,
            // because a catch block for Exception in a caller does not stop an Error.
            result = stripTags(source, keepSecrets);
        }
        result = resolveInlineRolls(result);
        result = resolveEnrichers(result);
        // The sweep removes any markup that the reader above let through. An angle bracket
        // that came from an entity waits behind a mark, thus the sweep keeps the text of the
        // author and removes only real markup.
        result = TAG.matcher(result).replaceAll("");
        result = normalize(result.replace(OPEN_MARK, '<').replace(CLOSE_MARK, '>'));
        return cut && !result.isEmpty() ? closeMarks(result) + "…" : result;
    }

    /** Gives {@code end}, or one less when a character of two halves would lose its second half. */
    private static int wholeCharacters(String text, int end) {
        return end > 0 && end < text.length() && Character.isHighSurrogate(text.charAt(end - 1)) ? end - 1 : end;
    }

    /** Converts chat HTML and cuts the result to {@code maxChars} on a word boundary. */
    public static String toMarkdown(String html, int maxChars) {
        return truncate(toMarkdown(html), maxChars);
    }

    /** Converts chat HTML for an embed description. */
    public static String toDescription(String html) {
        return toMarkdown(html, DESCRIPTION_LIMIT);
    }

    /**
     * Converts HTML for an embed description, for a reader who is possibly a GM.
     *
     * @param keepSecrets true only when the reader is a GM, who reads the secret blocks in
     *                    Foundry also
     */
    public static String toDescription(String html, boolean keepSecrets) {
        return truncate(toMarkdown(html, keepSecrets), DESCRIPTION_LIMIT);
    }

    /** Converts chat HTML for an embed field value. */
    public static String toField(String html) {
        return toMarkdown(html, FIELD_LIMIT);
    }

    /**
     * Converts chat HTML into one line, for a list row such as the chat history. Line breaks
     * become a middle dot, thus the row keeps the structure of the message without the height.
     */
    public static String toPlainLine(String html, int maxChars) {
        String text = toMarkdown(html);
        if (text.isEmpty()) return "";
        text = BULLET_MARK.matcher(text).replaceAll("");
        text = LINE_RUN.matcher(text).replaceAll(" · ");
        text = SPACE_RUN.matcher(text).replaceAll(" ");
        return truncate(text.strip(), maxChars);
    }

    /**
     * Cuts text to {@code maxChars} and adds an ellipsis. The cut goes back to the last space,
     * thus the text never breaks in the middle of a word. A short text comes back unchanged.
     */
    public static String truncate(String text, int maxChars) {
        if (text == null || maxChars <= 0) return "";
        if (text.length() <= maxChars) return text;
        int cut = maxChars - 1;
        for (int i = cut; i > 0; i--) {
            if (Character.isWhitespace(text.charAt(i))) {
                if (i > maxChars / 2) cut = i;
                break;
            }
        }
        // A cut between the two halves of a character would leave a half that shows as "?".
        if (cut > 0 && Character.isHighSurrogate(text.charAt(cut - 1))) cut--;
        // A backslash that lost the character that it escapes would show as text.
        if (isEscaped(text, cut)) cut--;
        return closeMarks(text.substring(0, cut).stripTrailing()) + "…";
    }

    /**
     * Escapes Discord text for a Foundry chat {@code content} field. Foundry shows that field
     * as HTML, thus a raw angle bracket from a Discord user would become live markup in every
     * browser of the world. Returns an empty string for null.
     */
    public static String escape(String text) {
        if (text == null) return "";
        StringBuilder sb = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#39;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * Gives the text of chat content with every entity decoded, so that two spellings of the
     * same text compare as equal. Foundry cleans the HTML of a new chat message, and that
     * changes the entities: {@code &#39;} becomes {@code '} and {@code &quot;} becomes
     * {@code "}. Returns an empty string for null.
     */
    public static String echoKey(String html) {
        return decodeEntities(html);
    }

    // Tag and class tables

    private static final Set<String> VOID_TAGS = Set.of(
        "area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta",
        "param", "source", "track", "wbr");

    /** Tags whose content is text up to their own close tag. A browser reads no tag in it. */
    private static final Set<String> RAW_TEXT_TAGS = Set.of("script", "style", "textarea", "title");

    /**
     * More tags of this type. The reader knows them only inside a secret block, where a
     * close tag in their text must not end the block. Outside a secret block, a tag of
     * this type with no close tag would hide the text after it.
     */
    private static final Set<String> SECRET_RAW_TEXT_TAGS =
        Set.of("xmp", "iframe", "noembed", "noframes", "noscript");

    /**
     * Tags that hide the elements outside them from a close tag. A browser ignores the
     * close tag of a secret block while one of these is open inside the block. A table
     * cell and a caption have the same effect, and they are always inside a table.
     */
    private static final Set<String> SCOPE_TAGS = Set.of("table", "template", "object", "marquee", "select");

    /** Tags that carry no reader text. The chrome of a card lives here. */
    private static final Set<String> DROP_TAGS = Set.of(
        "img", "script", "style", "svg", "path", "use", "button", "input", "textarea",
        "select", "option", "iframe", "noscript", "template", "picture", "source",
        "track", "meta", "link", "head", "video", "audio", "canvas");

    /** Tags that end the current line. */
    private static final Set<String> BLOCK_TAGS = Set.of(
        "div", "section", "article", "aside", "header", "footer", "nav", "main", "form",
        "dl", "dt", "dd", "figure", "figcaption", "address", "fieldset", "legend",
        "table", "tbody", "thead", "tfoot", "td", "th");

    /** Tags that leave a blank line, thus the reader sees a break between blocks. */
    private static final Set<String> PARAGRAPH_TAGS = Set.of("p", "pre", "hr");

    /** Classes that mark chrome, such as a chevron, a tooltip or a button row. */
    private static final Set<String> CHROME_CLASSES = Set.of(
        "card-buttons", "chat-control-icon", "collapsible-chevron", "dice-tooltip",
        "tooltip-part", "chat-controls", "message-metadata", "message-delete", "sr-only");

    /** Holds an angle bracket that an entity produced, thus the tag sweep leaves it alone. */
    private static final char OPEN_MARK = '\u0011';
    private static final char CLOSE_MARK = '\u0012';

    /** A tag holds no second "<", thus a "<" with no ">" costs one short scan. */
    private static final Pattern TAG = Pattern.compile("</?[A-Za-z][^<>]*>");
    private static final Pattern BREAK_TAG =
        Pattern.compile("(?i)</(p|div|section|li|tr|h[1-6]|blockquote)\\s*>|<br\\s*/?>");
    private static final Pattern SPACE_RUN = Pattern.compile("[ \\t\\u00a0]+");
    private static final Pattern LINE_RUN = Pattern.compile("\\n+");
    private static final Pattern BULLET_MARK = Pattern.compile("(?m)^ *(?:- |\\d+\\. )");
    private static final Pattern BLANK_RUN = Pattern.compile("\\n{3,}");
    /** A space run inside a line. The lookbehind protects the indent of a nested bullet. */
    private static final Pattern INNER_SPACE_RUN = Pattern.compile("(?<=\\S)[ \\t]{2,}");
    private static final Pattern NUMERIC_ENTITY = Pattern.compile("&#(x?)([0-9A-Fa-f]+);");
    private static final Pattern NAMED_ENTITY = Pattern.compile("&([A-Za-z][A-Za-z0-9]{1,9});");
    /** The bound keeps the search short when the text holds an open label with no end. */
    private static final Pattern ENRICHER =
        Pattern.compile("[@&]([A-Za-z]+)\\[([^\\]\\[]*)\\](?:\\{([^}]{0,300}+)\\})?");
    private static final Pattern FOUNDRY_ID = Pattern.compile("[A-Za-z0-9]{16}");

    // The document tree

    /** One node of the parsed fragment. A text node holds text and no tag. */
    private static final class Node {
        final String tag;
        final String text;
        final List<String> classes;
        final List<Node> children = new ArrayList<>();
        /** The node that holds this node, and the level of this node below the root. */
        Node parent;
        int depth;

        private Node(String tag, String text, List<String> classes) {
            this.tag = tag;
            this.text = text;
            this.classes = classes;
        }

        static Node element(String tag, List<String> classes) {
            return new Node(tag, null, classes);
        }

        static Node text(String text) {
            return new Node(null, text, List.of());
        }

        boolean hasClass(String name) {
            return classes.contains(name);
        }
    }

    /** The result of the reader: the root, and the count that holds the size of the tree. */
    private static final class Tree {
        final Node root = Node.element("#root", List.of());
        private int nodes;
        /** True when the reader stopped at {@link #MAX_NODES}, before the end of the input. */
        boolean full;

        /** Counts one new node. Gives false when the tree has no room for it. */
        boolean hasRoom() {
            full = nodes >= MAX_NODES;
            if (!full) nodes++;
            return !full;
        }
    }

    /**
     * Reads an HTML fragment into a tree. The reader closes every open tag at the end and
     * ignores a close tag that matches no open tag, thus broken markup still gives a tree.
     *
     * <p>An unrevealed secret block gives no node. The reader looks only for the close tag of
     * the block, and counts the elements of the same name inside it. A close tag of a
     * different name does not end the block: in a browser, some of these tags end it and some
     * do not, and to hide too much is the safe side. For the same cause, a close tag of the
     * block does not end it while a table or a different tag of {@link #SCOPE_TAGS} is open
     * inside the block.
     *
     * <p>The reader stops when the tree is full. It adds no node while a secret block is
     * open, thus the stop is always outside such a block and the text after it stays out.
     */
    private static Tree parse(String html, boolean keepSecrets) {
        Tree tree = new Tree();
        Deque<Node> stack = new ArrayDeque<>();
        stack.push(tree.root);
        // The number of open elements for each tag name, thus a close tag with no open tag
        // does not read the full stack.
        Map<String, Integer> open = new HashMap<>();
        StringBuilder text = new StringBuilder();
        TagEnds ends = new TagEnds(html);
        // A declaration start after the last ">" has no end, thus it needs no search.
        int lastClose = html.lastIndexOf('>');
        // The tag name of the open secret block, and the number of open elements of that name.
        String secret = null;
        int secretOpen = 0;
        // The number of open elements of SCOPE_TAGS inside the secret block.
        int scopes = 0;
        int i = 0;
        int n = html.length();

        while (i < n) {
            char c = html.charAt(i);
            if (c != '<') {
                text.append(c);
                i++;
                continue;
            }
            if (html.startsWith("<!--", i)) {
                int close = html.indexOf("-->", i);
                i = close < 0 ? n : close + 3;
                continue;
            }
            if (html.startsWith("<!", i) || html.startsWith("<?", i)) {
                int close = i < lastClose ? html.indexOf('>', i) : -1;
                if (close < 0) {
                    text.append(c);
                    i++;
                    continue;
                }
                i = close + 1;
                continue;
            }
            int nameStart = i + 1;
            boolean closing = nameStart < n && html.charAt(nameStart) == '/';
            if (closing) nameStart++;
            if (nameStart >= n || !Character.isLetter(html.charAt(nameStart))) {
                // A bare angle bracket, such as the "<" of a comparison. Keep it as text.
                text.append(c);
                i++;
                continue;
            }
            int tagEnd = ends.find(i);
            if (tagEnd < 0) {
                text.append(c);
                i++;
                continue;
            }
            int nameEnd = nameEnd(html, nameStart);
            String name = html.substring(nameStart, nameEnd).toLowerCase(Locale.ROOT);

            if (secret != null) {
                boolean raw = false;
                if (name.equals(secret)) {
                    // An element that opens inside a table ends with the table at the latest,
                    // thus the count changes only outside.
                    if (scopes == 0) secretOpen += closing ? -1 : 1;
                    if (secretOpen == 0) {
                        secret = null;
                        text.setLength(0);
                    }
                } else if (SCOPE_TAGS.contains(name)) {
                    scopes = Math.max(0, scopes + (closing ? -1 : 1));
                } else if (!closing) {
                    // A browser reads all that comes after this tag as its text.
                    if (name.equals("plaintext")) break;
                    raw = RAW_TEXT_TAGS.contains(name) || SECRET_RAW_TEXT_TAGS.contains(name);
                }
                i = raw ? skipRawText(html, tagEnd + 1, name, ends) : tagEnd + 1;
                continue;
            }

            if (text.length() > 0 && !tree.hasRoom()) return tree;
            flush(text, holder(stack.peek()));

            if (closing) {
                pop(stack, open, name);
                i = tagEnd + 1;
                continue;
            }
            // Inside an SVG image or a formula, a tag such as <title/> is an empty element.
            boolean empty = (open.getOrDefault("svg", 0) > 0 || open.getOrDefault("math", 0) > 0)
                && endsWithSlash(html, nameEnd, tagEnd);
            if (RAW_TEXT_TAGS.contains(name) && !empty) {
                i = skipRawText(html, tagEnd + 1, name, ends);
                continue;
            }

            List<String> classes = classesOf(html, nameEnd, tagEnd);
            boolean isVoid = VOID_TAGS.contains(name);
            if (!keepSecrets && isSecret(classes)) {
                // A browser ignores the "/" at the end of a tag that is not a void tag, thus
                // the block is open after such a tag.
                if (!isVoid) {
                    secret = name;
                    secretOpen = 1;
                }
                i = tagEnd + 1;
                continue;
            }
            if (!tree.hasRoom()) return tree;
            Node element = Node.element(name, lowerCase(classes));
            attach(stack.peek(), element);
            if (!isVoid && !endsWithSlash(html, nameEnd, tagEnd)) {
                stack.push(element);
                open.merge(name, 1, Integer::sum);
            }
            i = tagEnd + 1;
        }
        // The text of a secret block with no close tag stays out.
        if (secret == null && text.length() > 0 && tree.hasRoom()) flush(text, holder(stack.peek()));
        return tree;
    }

    private static int nameEnd(String html, int nameStart) {
        int end = nameStart;
        while (end < html.length() && isNameChar(html.charAt(end))) end++;
        return end;
    }

    /** True for a tag such as {@code <br />}: the last character before the ">" is a "/". */
    private static boolean endsWithSlash(String html, int from, int tagEnd) {
        int last = tagEnd - 1;
        while (last >= from && Character.isWhitespace(html.charAt(last))) last--;
        return last >= from && html.charAt(last) == '/';
    }

    // The states of a tag, from the tag name to the ">". They follow the HTML standard.
    private static final int TAG_NAME = 0;
    private static final int BEFORE_ATTRIBUTE = 1;
    private static final int ATTRIBUTE_NAME = 2;
    private static final int AFTER_ATTRIBUTE_NAME = 3;
    private static final int BEFORE_VALUE = 4;
    private static final int DOUBLE_QUOTED = 5;
    private static final int SINGLE_QUOTED = 6;
    private static final int UNQUOTED = 7;
    private static final int TAG_END = 8;

    private static boolean isTagSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f';
    }

    /**
     * Gives the state after one character of a tag. A quote mark starts a quoted value only
     * after "=". In each other place it is a usual character, as in {@code title=don't}.
     */
    private static int nextState(int state, char c) {
        boolean space = isTagSpace(c);
        switch (state) {
            case TAG_NAME:
                return space || c == '/' ? BEFORE_ATTRIBUTE : c == '>' ? TAG_END : TAG_NAME;
            case BEFORE_ATTRIBUTE:
                return space || c == '/' ? BEFORE_ATTRIBUTE : c == '>' ? TAG_END : ATTRIBUTE_NAME;
            case ATTRIBUTE_NAME:
            case AFTER_ATTRIBUTE_NAME:
                if (space) return AFTER_ATTRIBUTE_NAME;
                return c == '/' ? BEFORE_ATTRIBUTE : c == '=' ? BEFORE_VALUE : c == '>' ? TAG_END : ATTRIBUTE_NAME;
            case BEFORE_VALUE:
                if (space) return BEFORE_VALUE;
                return c == '"' ? DOUBLE_QUOTED : c == '\'' ? SINGLE_QUOTED : c == '>' ? TAG_END : UNQUOTED;
            case DOUBLE_QUOTED:
                return c == '"' ? BEFORE_ATTRIBUTE : DOUBLE_QUOTED;
            case SINGLE_QUOTED:
                return c == '\'' ? BEFORE_ATTRIBUTE : SINGLE_QUOTED;
            default:
                return space ? BEFORE_ATTRIBUTE : c == '>' ? TAG_END : UNQUOTED;
        }
    }

    /**
     * Finds the ">" that ends a tag. A quoted attribute value can hold a ">".
     *
     * <p>A search that fails reads to the end of the input. Broken markup can hold thousands
     * of tag starts with no end, thus a later search must not read the same text again. Two
     * searches that have the same state at the same position have the same result. Thus the
     * class records each state that a search had at each position, and a search that comes
     * to a recorded state stops with no end. This is correct because the reader only moves
     * forward: a search that found its end left its records before that end, and no later
     * search starts there.
     */
    private static final class TagEnds {
        private final String html;
        /** For each position, one bit for each state that a search had there. */
        private final byte[] seen;

        TagEnds(String html) {
            this.html = html;
            this.seen = new byte[html.length()];
        }

        /** Gives the index of the ">" that ends the tag at {@code start}, or -1. */
        int find(int start) {
            int i = start + 1;
            if (i < html.length() && html.charAt(i) == '/') i++;
            int state = TAG_NAME;
            for (; i < html.length(); i++) {
                int bit = 1 << state;
                if ((seen[i] & bit) != 0) return -1;
                seen[i] |= (byte) bit;
                state = nextState(state, html.charAt(i));
                if (state == TAG_END) return i;
            }
            return -1;
        }
    }

    private static int skipRawText(String html, int from, String name, TagEnds ends) {
        String close = "</" + name;
        int last = html.length() - close.length();
        for (int at = from; at <= last; at++) {
            if (html.regionMatches(true, at, close, 0, close.length())) {
                int end = ends.find(at);
                return end < 0 ? html.length() : end + 1;
            }
        }
        return html.length();
    }

    /** Gives the node that takes the content of an open element. */
    private static Node holder(Node open) {
        return open.depth < MAX_DEPTH ? open : open.parent;
    }

    private static void attach(Node open, Node element) {
        Node parent = holder(open);
        element.parent = parent;
        element.depth = parent.depth + 1;
        parent.children.add(element);
    }

    private static boolean isNameChar(char c) {
        return Character.isLetterOrDigit(c) || c == '-' || c == '_' || c == ':';
    }

    private static void flush(StringBuilder text, Node parent) {
        if (text.length() == 0) return;
        parent.children.add(Node.text(text.toString()));
        text.setLength(0);
    }

    /** Closes the named tag. A close tag with no open tag above it does nothing. */
    private static void pop(Deque<Node> stack, Map<String, Integer> open, String name) {
        if (open.getOrDefault(name, 0) == 0) return;
        while (stack.size() > 1) {
            Node node = stack.pop();
            open.merge(node.tag, -1, Integer::sum);
            if (name.equals(node.tag)) return;
        }
    }

    /**
     * True for a secret block that the GM did not reveal. Foundry hides
     * {@code section.secret:not(.revealed)}, and a browser compares a class name with exact
     * case. This test hides more: each element, and each letter case of "secret". Only the
     * exact word "revealed" shows the block.
     */
    private static boolean isSecret(List<String> classes) {
        boolean secret = false;
        for (String name : classes) {
            if (name.equals("revealed")) return false;
            if (name.equalsIgnoreCase("secret")) secret = true;
        }
        return secret;
    }

    /** The longest {@code class} value that the reader splits. A real element has fewer than 20 names. */
    static final int MAX_CLASS_VALUE = 2000;

    /** The class list of a tag whose {@code class} value is longer than {@link #MAX_CLASS_VALUE}. */
    private static final List<String> TOO_MANY_CLASSES = List.of("secret");

    /**
     * Gives the class names of a tag, from its first {@code class} attribute, as a browser
     * reads them.
     *
     * @param from the end of the tag name
     * @param tagEnd the index of the ">" of the tag
     */
    private static List<String> classesOf(String html, int from, int tagEnd) {
        String value = classAttribute(html, from, tagEnd);
        if (value == null || value.isBlank()) return List.of();
        // The node limit does not count class names, thus a very long class list would use
        // the memory that the limit saves. The word "secret" can be in the part that the
        // reader does not read, thus such a tag is a secret block.
        if (value.length() > MAX_CLASS_VALUE) return TOO_MANY_CLASSES;
        List<String> out = new ArrayList<>();
        // A browser decodes an entity in a class name, thus this reader does also.
        for (String part : decodeEntities(value).trim().split("\\s+")) {
            if (!part.isEmpty()) out.add(part);
        }
        return out;
    }

    /** Reads the attributes of a tag one by one, and gives the value of the first "class". */
    private static String classAttribute(String html, int from, int tagEnd) {
        int i = from;
        // A browser reads each character up to a space or a "/" as a part of the tag name.
        while (i < tagEnd && !isTagSpace(html.charAt(i)) && html.charAt(i) != '/') i++;
        while (i < tagEnd) {
            char c = html.charAt(i);
            if (isTagSpace(c) || c == '/') {
                i++;
                continue;
            }
            // The first character is a part of the name, also when it is "=".
            int nameStart = i++;
            while (i < tagEnd && !isTagSpace(html.charAt(i)) && html.charAt(i) != '/' && html.charAt(i) != '=') i++;
            int nameEnd = i;
            while (i < tagEnd && isTagSpace(html.charAt(i))) i++;
            String value = "";
            if (i < tagEnd && html.charAt(i) == '=') {
                i++;
                while (i < tagEnd && isTagSpace(html.charAt(i))) i++;
                char quote = i < tagEnd ? html.charAt(i) : 0;
                boolean quoted = quote == '"' || quote == '\'';
                int valueStart = quoted ? ++i : i;
                while (i < tagEnd && (quoted ? html.charAt(i) != quote : !isTagSpace(html.charAt(i)))) i++;
                value = html.substring(valueStart, i);
                if (quoted && i < tagEnd) i++;
            }
            if (nameEnd - nameStart == 5 && html.regionMatches(true, nameStart, "class", 0, 5)) return value;
        }
        return null;
    }

    private static List<String> lowerCase(List<String> names) {
        if (names.isEmpty()) return names;
        List<String> out = new ArrayList<>(names.size());
        for (String name : names) out.add(name.toLowerCase(Locale.ROOT));
        return out;
    }

    // The writer

    /** Collects markdown and keeps the spacing correct between the pieces. */
    private static final class Out {
        private final StringBuilder sb = new StringBuilder();
        private final boolean keepLeadingSpace;
        /** The list level of this writer, and the spaces that start each line after the first. */
        private final int level;
        private final String indent;
        /** One flag for all the writers of a conversion: true when a writer dropped text. */
        private final boolean[] stopped;
        /** The marker characters that content text escapes: those of the emphasis around it. */
        private final String escaped;

        Out() {
            this(false, 0, new boolean[1], "");
        }

        private Out(boolean keepLeadingSpace, int level, boolean[] stopped, String escaped) {
            this.keepLeadingSpace = keepLeadingSpace;
            this.level = level;
            this.indent = "  ".repeat(Math.min(level, MAX_INDENT_LEVELS));
            this.escaped = escaped;
            this.stopped = stopped;
        }

        /**
         * Gives a writer for the content of one element. Such a writer keeps a leading space,
         * because the caller decides where it goes.
         */
        Out part() {
            return new Out(true, 0, stopped, "");
        }

        /**
         * Gives a writer for the content of an emphasis. A marker character in the text of
         * Foundry would end the emphasis early, thus the writer puts a backslash before it.
         * The writer also escapes the marker characters of the emphasis around it.
         */
        Out emphasis(char marker) {
            return new Out(true, 0, stopped, escaped.indexOf(marker) < 0 ? escaped + marker : escaped);
        }

        /**
         * Gives a writer for the content of a list item. Its lines already have the indent of
         * their level, thus no level above adds spaces to them again.
         */
        Out item() {
            return new Out(true, level + 1, stopped, "");
        }

        /** True when a writer of this conversion is full. No more content text goes in. */
        boolean stopped() {
            return stopped[0];
        }

        /** Adds content text. A run of whitespace becomes one space. */
        void text(String raw) {
            if (stopped[0]) return;
            String s = SPACE_RUN.matcher(raw.replace('\n', ' ').replace('\r', ' ')).replaceAll(" ");
            if (s.isEmpty()) return;
            boolean drop = sb.length() == 0 ? !keepLeadingSpace : (last() == ' ' || last() == '\n');
            if (s.charAt(0) == ' ' && drop) s = s.substring(1);
            if (s.isEmpty()) return;
            append(escaped.isEmpty() ? s : escape(s), false);
        }

        /**
         * Puts a backslash before each marker character, and before each backslash.
         *
         * <p>The markers of an underline and of a strike have two characters. One such
         * character between two different characters is no half of a marker, thus it gets no
         * backslash. Discord would show that backslash in a link such as
         * {@code https://example.com/my_page}.
         */
        private String escape(String s) {
            StringBuilder out = new StringBuilder(s.length() + 8);
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '\\' || (escaped.indexOf(c) >= 0 && (c == '*' || canPair(s, i)))) out.append('\\');
                out.append(c);
            }
            return out.toString();
        }

        /**
         * True when the character has the same character beside it. True also at the two
         * ends of the text, because the text beside it comes from a different call.
         */
        private static boolean canPair(String s, int i) {
            char c = s.charAt(i);
            return i == 0 || i == s.length() - 1 || s.charAt(i - 1) == c || s.charAt(i + 1) == c;
        }

        /**
         * Adds ready markdown, such as a marker or a rendered block. Each line after the
         * first gets the indent of this writer.
         */
        void write(String s) {
            append(s, true);
        }

        /** Adds the block of a list item, whose lines already have their indent. */
        void writeItem(String s) {
            append(s, false);
        }

        /**
         * A full writer drops the text. A block still goes in after a different writer is
         * full, because that block can be the one that holds the text of the full writer.
         */
        private void append(String s, boolean indentLines) {
            if (s.isEmpty()) return;
            int room = MAX_OUTPUT - sb.length();
            if (s.length() > room) {
                stopped[0] = true;
                if (room <= 0) return;
                s = s.substring(0, wholeCharacters(s, room));
            }
            if (sb.length() > 0 && last() == '\n') sb.append(indent);
            sb.append(indentLines && !indent.isEmpty() ? s.replace("\n", "\n" + indent) : s);
        }

        /** Ends the current line. */
        void newLine() {
            trimEnd();
            if (sb.length() == 0 || last() == '\n') return;
            sb.append('\n');
        }

        /** Leaves one blank line, thus the next block starts apart from this one. */
        void paragraph() {
            trimEnd();
            if (sb.length() == 0) return;
            int have = 0;
            for (int i = sb.length() - 1; i >= 0 && sb.charAt(i) == '\n'; i--) have++;
            for (int i = have; i < 2; i++) sb.append('\n');
        }

        String value() {
            return sb.toString();
        }

        private char last() {
            return sb.charAt(sb.length() - 1);
        }

        private void trimEnd() {
            while (sb.length() > 0 && (last() == ' ' || last() == '\t')) sb.setLength(sb.length() - 1);
        }
    }

    // The renderer

    private static void renderChildren(Node node, Out out) {
        for (Node child : node.children) render(child, out);
    }

    /** Renders the content of a node apart from {@code out}, for a caller that changes it. */
    private static String renderChildrenToString(Node node, Out out) {
        Out part = out.part();
        renderChildren(node, part);
        return part.value();
    }

    private static void render(Node node, Out out) {
        if (out.stopped()) return;
        if (node.tag == null) {
            out.text(decodeEntities(node.text));
            return;
        }
        if (DROP_TAGS.contains(node.tag) || isChrome(node)) return;
        if (node.hasClass("chat-card")) {
            renderCard(node, out);
            return;
        }
        if (node.hasClass("dice-roll")) {
            renderRoll(node, out);
            return;
        }
        switch (node.tag) {
            case "br" -> out.newLine();
            case "hr" -> out.paragraph();
            case "strong", "b" -> emphasis(node, out, "**");
            case "em", "i", "cite", "var" -> emphasis(node, out, "*");
            case "u", "ins" -> emphasis(node, out, "__");
            case "s", "del", "strike" -> emphasis(node, out, "~~");
            case "code", "kbd", "samp" -> emphasis(node, out, "`");
            case "h1", "h2", "h3", "h4", "h5", "h6" -> heading(node, out);
            case "ul" -> list(node, out, false);
            case "ol" -> list(node, out, true);
            case "li" -> item(node, out, "- ");
            case "tr" -> row(node, out);
            case "blockquote" -> quote(node, out);
            default -> {
                if (node.hasClass("title")) {
                    out.newLine();
                    emphasis(node, out, "**");
                    out.newLine();
                    return;
                }
                boolean paragraph = PARAGRAPH_TAGS.contains(node.tag);
                boolean block = paragraph || BLOCK_TAGS.contains(node.tag);
                if (paragraph) out.paragraph();
                else if (block) out.newLine();
                renderChildren(node, out);
                if (paragraph) out.paragraph();
                else if (block) out.newLine();
            }
        }
    }

    /** True for an icon element and for the known chrome of a chat card. */
    private static boolean isChrome(Node node) {
        for (String cls : node.classes) {
            if (cls.startsWith("fa-") || cls.equals("fa") || cls.equals("fas") || cls.equals("far")
                || cls.equals("fab") || cls.equals("fal") || cls.equals("fad")) return true;
            if (CHROME_CLASSES.contains(cls)) return true;
        }
        return false;
    }

    /**
     * Wraps the text of a node in a markdown marker. The marker stays next to the text,
     * because Discord shows a marker with a space beside it as plain text. Content that runs
     * over more than one line goes out without a marker.
     *
     * <p>The text of Foundry can hold a marker character, such as the asterisk of "2 * 3".
     * The writer of the content escapes it. Discord reads no escape inside a code marker,
     * thus code text with a backtick goes out with no marker and with the backtick escaped.
     */
    private static void emphasis(Node node, Out out, String marker) {
        boolean code = marker.equals("`");
        Out content = code ? out.part() : out.emphasis(marker.charAt(0));
        renderChildren(node, content);
        String inner = content.value();
        if (inner.isBlank()) return;
        if (code && inner.indexOf('`') >= 0) {
            inner = inner.replace("`", "\\`");
            marker = "";
        }
        if (inner.indexOf('\n') >= 0) {
            out.newLine();
            out.write(normalize(inner));
            out.newLine();
            return;
        }
        if (Character.isWhitespace(inner.charAt(0))) out.text(" ");
        out.write(marker + inner.strip() + marker);
        if (Character.isWhitespace(inner.charAt(inner.length() - 1))) out.text(" ");
    }

    private static void heading(Node node, Out out) {
        Out content = out.emphasis('*');
        renderChildren(node, content);
        String inner = normalize(content.value());
        if (inner.isEmpty()) return;
        out.paragraph();
        out.write("**" + inner.replace("\n", " ") + "**");
        out.newLine();
    }

    /**
     * Puts plain text between bold markers. An asterisk in the text would end the bold text
     * early, thus it gets a backslash, and each backslash of the text gets one also.
     */
    private static String bold(String text) {
        return "**" + text.replace("\\", "\\\\").replace("*", "\\*") + "**";
    }

    private static void list(Node node, Out out, boolean ordered) {
        out.newLine();
        int index = 1;
        for (Node child : node.children) {
            if (child.tag != null && child.tag.equals("li")) {
                item(child, out, ordered ? (index++) + ". " : "- ");
            } else {
                render(child, out);
            }
        }
        out.newLine();
    }

    /**
     * Writes one bullet. A nested list moves right by two spaces for each level, up to
     * {@link #MAX_INDENT_LEVELS} levels. The writer of the item adds the indent of its level
     * to each line one time, and the result goes into {@code out} as it is.
     */
    private static void item(Node node, Out out, String bullet) {
        Out content = out.item();
        renderChildren(node, content);
        String inner = content.value().strip();
        if (inner.isEmpty()) return;
        out.newLine();
        out.writeItem(bullet + inner);
        out.newLine();
    }

    private static void row(Node node, Out out) {
        List<String> cells = new ArrayList<>();
        for (Node child : node.children) {
            if (child.tag == null) continue;
            String cell = normalize(renderChildrenToString(child, out)).replace("\n", " ");
            if (!cell.isEmpty()) cells.add(cell);
        }
        if (cells.isEmpty()) return;
        out.newLine();
        out.write(String.join(" | ", cells));
        out.newLine();
    }

    private static void quote(Node node, Out out) {
        // The writer gives no run of blank lines, thus the content needs no full cleanup.
        String inner = renderChildrenToString(node, out).strip();
        if (inner.isEmpty()) return;
        out.paragraph();
        out.write("> " + inner.replace("\n", "\n> "));
        out.paragraph();
    }

    // The dnd5e chat card

    /**
     * Writes a dnd5e chat card as a heading line and a body. The heading holds the item name
     * and the item type. The body holds the card content. The icon, the chevron and the button
     * row go away. A card with a shape that this method does not know goes to the general
     * rules instead.
     */
    private static void renderCard(Node card, Out out) {
        Node title = firstByClass(card, "title");
        List<Node> content = new ArrayList<>();
        collectByClass(card, "card-content", content);
        if (title == null || content.isEmpty()) {
            out.newLine();
            renderChildren(card, out);
            out.newLine();
            return;
        }
        String name = textOf(title);
        Node subtitle = firstByClass(card, "subtitle");
        String type = subtitle == null ? "" : textOf(subtitle);

        StringBuilder body = new StringBuilder();
        for (Node part : content) {
            String text = normalize(renderChildrenToString(part, out));
            if (text.isEmpty()) continue;
            if (body.length() > 0) body.append("\n");
            body.append(text);
        }

        String heading = name.isEmpty() ? "" : bold(name);
        if (!type.isEmpty()) heading = heading.isEmpty() ? type : heading + " — " + type;
        if (heading.isEmpty() && body.length() == 0) return;

        out.paragraph();
        if (!heading.isEmpty()) {
            out.write(heading);
            out.newLine();
        }
        if (body.length() > 0) {
            out.write(body.toString());
            out.newLine();
        }
        out.paragraph();
    }

    /**
     * Writes the roll block of Foundry as one line, such as "1d20 + 5 = 18". The block holds
     * the formula, a tooltip with every die, and the total. The tooltip goes away, because the
     * roll stream shows the dice already. A block of another shape goes to the general rules.
     */
    private static void renderRoll(Node roll, Out out) {
        Node formulaNode = firstByClass(roll, "dice-formula");
        Node totalNode = firstByClass(roll, "dice-total");
        String formula = formulaNode == null ? "" : textOf(formulaNode);
        String total = totalNode == null ? "" : textOf(totalNode);
        if (total.isEmpty() && formula.isEmpty()) {
            out.newLine();
            renderChildren(roll, out);
            out.newLine();
            return;
        }
        out.newLine();
        if (formula.isEmpty()) out.write(bold(total));
        else if (total.isEmpty()) out.write(formula);
        else out.write(formula + " = " + bold(total));
        out.newLine();
    }

    private static Node firstByClass(Node node, String cls) {
        for (Node child : node.children) {
            if (child.tag == null || DROP_TAGS.contains(child.tag)) continue;
            if (child.hasClass(cls)) return child;
            Node hit = firstByClass(child, cls);
            if (hit != null) return hit;
        }
        return null;
    }

    /** Collects the top-most elements with a class. A match hides its own descendants. */
    private static void collectByClass(Node node, String cls, List<Node> found) {
        for (Node child : node.children) {
            if (child.tag == null || DROP_TAGS.contains(child.tag)) continue;
            if (child.hasClass(cls)) found.add(child);
            else collectByClass(child, cls, found);
        }
    }

    /** Reads the plain text of a node, with no markers. */
    private static String textOf(Node node) {
        StringBuilder sb = new StringBuilder();
        appendText(node, sb);
        return SPACE_RUN.matcher(sb.toString().replace('\n', ' ')).replaceAll(" ").strip();
    }

    private static void appendText(Node node, StringBuilder sb) {
        for (Node child : node.children) {
            if (child.tag == null) {
                sb.append(decodeEntities(child.text));
            } else if (!DROP_TAGS.contains(child.tag) && !isChrome(child)) {
                if (child.tag.equals("br")) sb.append(' ');
                appendText(child, sb);
            }
        }
    }

    // Enrichers and inline rolls

    /**
     * The longest formula and the longest label of an inline roll. No real roll comes near
     * this length. A longer roll stays in the text as it is, and a longer label stays behind
     * its formula. The limit of an enricher label is the same, in {@link #ENRICHER}.
     */
    private static final int MAX_ROLL_TEXT = 300;

    private static final Set<String> ROLL_COMMANDS =
        Set.of("r", "roll", "gmr", "gmroll", "br", "blindroll", "sr", "selfroll", "publicroll");

    /**
     * Replaces a Foundry inline roll with its label. A roll with no label shows the formula.
     * The reader gets "1d20 + 5" in place of "[[/r 1d20 + 5]]".
     */
    static String resolveInlineRolls(String text) {
        int open = text.indexOf("[[");
        if (open < 0) return text;
        StringBuilder out = new StringBuilder(text.length());
        int copied = 0;
        // The next "]]" stays known between two starts, thus a text of open marks with no
        // close mark costs one search and not one search for each mark.
        int close = -1;
        while (open >= 0) {
            if (close < open + 3) {
                close = text.indexOf("]]", open + 3);
                if (close < 0) break;
            }
            String inner = close - open - 2 > MAX_ROLL_TEXT ? null : text.substring(open + 2, close);
            if (inner == null || inner.indexOf('\n') >= 0 || inner.indexOf('\r') >= 0) {
                open = text.indexOf("[[", open + 1);
                continue;
            }
            int end = close + 2;
            String label = null;
            if (end < text.length() && text.charAt(end) == '{') {
                int limit = Math.min(text.length(), end + 2 + MAX_ROLL_TEXT);
                for (int k = end + 1; k < limit; k++) {
                    if (text.charAt(k) == '}') {
                        label = text.substring(end + 1, k);
                        end = k + 1;
                        break;
                    }
                }
            }
            out.append(text, copied, open);
            out.append(label != null && !label.isBlank() ? label.strip() : formulaOf(inner));
            copied = end;
            open = text.indexOf("[[", end);
        }
        return out.append(text, copied, text.length()).toString();
    }

    private static String formulaOf(String inner) {
        String s = inner.strip();
        if (!s.startsWith("/")) return s;
        int space = s.indexOf(' ');
        String command = (space < 0 ? s.substring(1) : s.substring(1, space)).toLowerCase(Locale.ROOT);
        if (ROLL_COMMANDS.contains(command)) return space < 0 ? "" : s.substring(space + 1).strip();
        return s.substring(1).strip();
    }

    /**
     * Replaces a Foundry enricher with its label. "@UUID[Actor.abc]{Bob}" becomes "Bob".
     * An enricher with no label falls back to the last part of the reference. A reference that
     * ends in a document id alone goes away, because an id tells the reader nothing.
     */
    private static String resolveEnrichers(String text) {
        if (text.indexOf('[') < 0) return text;
        Matcher m = ENRICHER.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String label = m.group(3);
            String value;
            if (label != null && !label.isBlank()) {
                value = label.strip();
            } else {
                value = fallbackLabel(m.group(2));
            }
            m.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static String fallbackLabel(String reference) {
        String ref = reference == null ? "" : reference.strip();
        int equals = ref.lastIndexOf('=');
        if (equals >= 0) ref = ref.substring(equals + 1).strip();
        int dot = ref.lastIndexOf('.');
        String tail = dot >= 0 ? ref.substring(dot + 1) : ref;
        if (tail.isEmpty() || FOUNDRY_ID.matcher(tail).matches()) return "";
        return tail;
    }

    // Text helpers

    private static final Map<String, String> ENTITIES = namedEntities();

    private static Map<String, String> namedEntities() {
        Map<String, String> m = new HashMap<>();
        m.put("amp", "&");
        m.put("lt", String.valueOf(OPEN_MARK));
        m.put("gt", String.valueOf(CLOSE_MARK));
        m.put("quot", "\"");
        m.put("apos", "'");
        m.put("nbsp", " ");
        m.put("ensp", " ");
        m.put("emsp", " ");
        m.put("thinsp", " ");
        m.put("shy", "");
        m.put("ndash", "–");
        m.put("mdash", "—");
        m.put("hellip", "…");
        m.put("lsquo", "‘");
        m.put("rsquo", "’");
        m.put("ldquo", "“");
        m.put("rdquo", "”");
        m.put("laquo", "«");
        m.put("raquo", "»");
        m.put("bull", "•");
        m.put("middot", "·");
        m.put("times", "×");
        m.put("divide", "÷");
        m.put("minus", "−");
        m.put("plusmn", "±");
        m.put("deg", "°");
        m.put("copy", "©");
        m.put("reg", "®");
        m.put("trade", "™");
        m.put("frac12", "½");
        m.put("frac14", "¼");
        m.put("frac34", "¾");
        m.put("dagger", "†");
        m.put("sect", "§");
        m.put("para", "¶");
        m.put("larr", "←");
        m.put("rarr", "→");
        m.put("harr", "↔");
        return Map.copyOf(m);
    }

    /** Decodes the named and the numeric HTML entities. An unknown entity stays as it is. */
    private static String decodeEntities(String text) {
        if (text == null || text.indexOf('&') < 0) return text == null ? "" : text;
        Matcher numeric = NUMERIC_ENTITY.matcher(text);
        StringBuilder step = new StringBuilder();
        while (numeric.find()) {
            String replacement = numeric.group();
            try {
                int radix = numeric.group(1).isEmpty() ? 10 : 16;
                int code = Integer.parseInt(numeric.group(2), radix);
                if (code == '<' || code == '>') {
                    // As for the named form, the mark keeps the sweep away from author text.
                    replacement = String.valueOf(code == '<' ? OPEN_MARK : CLOSE_MARK);
                } else if (code > 0 && code <= Character.MAX_CODE_POINT) {
                    replacement = new String(Character.toChars(code));
                }
            } catch (RuntimeException e) {
                // Keep the original text for a number that no character matches.
            }
            numeric.appendReplacement(step, Matcher.quoteReplacement(replacement));
        }
        numeric.appendTail(step);

        Matcher named = NAMED_ENTITY.matcher(step.toString());
        StringBuilder out = new StringBuilder();
        while (named.find()) {
            String value = ENTITIES.get(named.group(1).toLowerCase(Locale.ROOT));
            named.appendReplacement(out, Matcher.quoteReplacement(value != null ? value : named.group()));
        }
        named.appendTail(out);
        return out.toString();
    }

    /** The fallback path. It removes every tag and keeps the text. */
    static String stripTags(String html, boolean keepSecrets) {
        if (!keepSecrets) html = beforeSecret(html);
        String text = BREAK_TAG.matcher(html.replace("\r", "")).replaceAll("\n");
        text = TAG.matcher(text).replaceAll("");
        text = decodeEntities(text);
        StringBuilder out = new StringBuilder();
        for (String line : text.split("\n", -1)) {
            if (out.length() > 0) out.append('\n');
            out.append(SPACE_RUN.matcher(line).replaceAll(" ").strip());
        }
        return out.toString();
    }

    /**
     * Gives the text before the first secret block. The fallback path has no tree and cannot
     * find where a block ends, thus it drops all that comes after the start of the block.
     */
    private static String beforeSecret(String html) {
        TagEnds ends = new TagEnds(html);
        for (int i = html.indexOf('<'); i >= 0; i = html.indexOf('<', i + 1)) {
            if (i + 1 >= html.length() || !Character.isLetter(html.charAt(i + 1))) continue;
            int end = ends.find(i);
            if (end < 0) continue;
            if (isSecret(classesOf(html, nameEnd(html, i + 1), end))) return html.substring(0, i);
            i = end;
        }
        return html;
    }

    static String normalize(String text) {
        String out = stripLineEnds(text.replace("\r", ""));
        out = INNER_SPACE_RUN.matcher(out).replaceAll(" ");
        out = BLANK_RUN.matcher(out).replaceAll("\n\n");
        return out.strip();
    }

    /**
     * Removes the spaces and the tabs at the end of each line. This is a loop and not a
     * pattern, because a pattern starts again at each space of a long indent.
     */
    private static String stripLineEnds(String text) {
        StringBuilder out = new StringBuilder(text.length());
        int kept = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n') out.setLength(kept);
            out.append(c);
            if (c != ' ' && c != '\t') kept = out.length();
        }
        out.setLength(kept);
        return out.toString();
    }

    /** The markers that come in pairs. Bold is before italic, because italic uses one of its characters. */
    private static final String[] PAIRED_MARKS = {"**", "__", "~~", "`", "*"};

    /** Removes each marker that a cut left without its pair. */
    private static String closeMarks(String text) {
        for (String mark : PAIRED_MARKS) {
            int count = 0;
            int last = -1;
            int at = nextMark(text, mark, 0);
            while (at >= 0) {
                count++;
                last = at;
                at = nextMark(text, mark, at + mark.length());
            }
            if (count % 2 != 0) text = text.substring(0, last) + text.substring(last + mark.length());
        }
        return text;
    }

    /** The next position of a marker. An asterisk that is a part of a bold marker is not an italic marker. */
    private static int nextMark(String text, String mark, int from) {
        int at = text.indexOf(mark, from);
        while (at >= 0) {
            boolean paired = mark.equals("*") && ((at > 0 && text.charAt(at - 1) == '*')
                || (at + 1 < text.length() && text.charAt(at + 1) == '*'));
            if (!paired && !isEscaped(text, at)) return at;
            at = text.indexOf(mark, at + 1);
        }
        return -1;
    }

    /** True when an odd number of backslashes is before the position: the character is text. */
    private static boolean isEscaped(String text, int at) {
        int slashes = 0;
        while (at - slashes > 0 && text.charAt(at - slashes - 1) == '\\') slashes++;
        return slashes % 2 == 1;
    }
}
