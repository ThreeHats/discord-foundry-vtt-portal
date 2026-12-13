package io.github.threehats.portal.format;

import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves that Foundry chat HTML reaches Discord as readable markdown and never as markup. */
class FoundryHtmlTest {

    /** The real dnd5e feature card from the rotfm world, byte for byte. */
    private static final String DND5E_ITEM_CARD = """
        <div class="dnd5e2 chat-card item-card" data-actor-id="ZPNkdkJllPu9Ov9w" data-item-id="YI4KvsvIB5cVvZnc">

            <section class="card-header description collapsible">

                <header class="summary">
                    <img class="gold-icon" src="icons/skills/melee/strike-axe-blood-red.webp" alt="Savage Attacks" />
                    <div class="name-stacked border">
                        <span class="title">Savage Attacks</span>
                        <span class="subtitle">
                            Feature
                        </span>
                    </div>
                    <i class="fas fa-chevron-down fa-fw"></i>
                </header>

                <section class="details collapsible-content card-content">
                    <div class="wrapper">
                        <div class="rd__b  rd__b--3"><p>When you score a critical hit with a melee weapon attack, you can roll one of the weapon's damage dice one additional time and add it to the extra damage of the critical hit.</p></div>
                    </div>
                </section>
            </section>


        </div>""";

    // The dnd5e chat card

    @Test
    void rendersTheDnd5eItemCardAsAHeadingAndABody() {
        assertEquals("""
            **Savage Attacks** — Feature
            When you score a critical hit with a melee weapon attack, you can roll one of the \
            weapon's damage dice one additional time and add it to the extra damage of the \
            critical hit.""",
            FoundryHtml.toMarkdown(DND5E_ITEM_CARD));
    }

    @Test
    void dropsEveryPieceOfCardChrome() {
        String out = FoundryHtml.toMarkdown(DND5E_ITEM_CARD);

        assertFalse(out.contains("<"), "no markup: " + out);
        assertFalse(out.contains("gold-icon"), "no image: " + out);
        assertFalse(out.contains("chevron"), "no chevron: " + out);
        assertFalse(out.contains("ZPNkdkJllPu9Ov9w"), "no data attribute: " + out);
    }

    @Test
    void keepsTheHeadingWhenTheCardHasNoSubtitle() {
        String html = """
            <div class="chat-card item-card">
              <header class="summary"><span class="title">Longsword</span></header>
              <section class="card-content"><p>A blade.</p></section>
            </div>""";

        assertEquals("**Longsword**\nA blade.", FoundryHtml.toMarkdown(html));
    }

    @Test
    void fallsBackToTheGeneralRulesForACardWithNoContentSection() {
        String html = """
            <div class="chat-card">
              <header class="summary"><span class="title">Fireball</span></header>
            </div>""";

        assertEquals("**Fireball**", FoundryHtml.toMarkdown(html));
    }

    @Test
    void dropsTheButtonRowOfAnActivationCardAndKeepsTheInlineRoll() {
        String html = """
            <div class="dnd5e2 chat-card activation-card" data-actor-id="a1" data-item-id="b2">
              <section class="card-header description collapsible">
                <header class="summary">
                  <img class="gold-icon" src="icons/weapons/swords/sword-broad-steel.webp" alt="Longsword" />
                  <div class="name-stacked border">
                    <span class="title">Longsword</span>
                    <span class="subtitle">Weapon &nbsp;Attack</span>
                  </div>
                  <i class="fas fa-chevron-down fa-fw"></i>
                </header>
                <section class="details collapsible-content card-content">
                  <div class="wrapper"><p>A versatile blade. It deals [[/r 1d8 + 3]]{1d8 + 3} slashing damage to @UUID[Actor.xyz]{the goblin}.</p></div>
                </section>
              </section>
              <div class="card-buttons">
                <button type="button" data-action="rollAttack"><i class="fas fa-dice-d20"></i> Attack</button>
                <button type="button" data-action="rollDamage">Damage</button>
              </div>
            </div>""";

        assertEquals("""
            **Longsword** — Weapon Attack
            A versatile blade. It deals 1d8 + 3 slashing damage to the goblin.""",
            FoundryHtml.toMarkdown(html));
    }

    @Test
    void rendersTwoCardsInOneMessage() {
        String html = DND5E_ITEM_CARD + DND5E_ITEM_CARD;
        String out = FoundryHtml.toMarkdown(html);

        assertEquals(2, out.split("\\*\\*Savage Attacks\\*\\*", -1).length - 1, out);
        assertTrue(out.contains("\n\n**Savage Attacks**"), "cards stay apart: " + out);
    }

    // Plain messages

    @Test
    void rendersAPlainParagraph() {
        assertEquals("I attack the goblin.",
            FoundryHtml.toMarkdown("<p>I attack the goblin.</p>"));
    }

    @Test
    void keepsAMessageThatHasNoMarkup() {
        assertEquals("hello table", FoundryHtml.toMarkdown("hello table"));
    }

    @Test
    void putsABlankLineBetweenParagraphs() {
        assertEquals("One.\n\nTwo.",
            FoundryHtml.toMarkdown("<p>One.</p>\n<p>Two.</p>"));
    }

    @Test
    void turnsALineBreakAndADivIntoALineBreak() {
        assertEquals("One\nTwo\nThree",
            FoundryHtml.toMarkdown("<div>One<br>Two</div><div>Three</div>"));
    }

    @Test
    void collapsesARunOfBlankLines() {
        assertEquals("One\n\nTwo",
            FoundryHtml.toMarkdown("<p>One</p><div></div><div></div><br><br><p>Two</p>"));
    }

    @Test
    void collapsesTheWhitespaceOfPrettyPrintedMarkup() {
        assertEquals("Athenix | HP : 7",
            FoundryHtml.toMarkdown("""
                <div class="dnd5e-cm hpMinus">
                    <span class="dnd5e-cm-text">
                        Athenix | HP : 7
                    </span>
                </div>"""));
    }

    // Emphasis

    @Test
    void mapsTheEmphasisTagsToMarkdown() {
        assertEquals("**bold** and *italic* and ~~gone~~ and __under__ and `code`",
            FoundryHtml.toMarkdown(
                "<b>bold</b> and <i>italic</i> and <s>gone</s> and <u>under</u> and <code>code</code>"));
    }

    @Test
    void movesASpaceOutOfAnEmphasisMarker() {
        assertEquals("a **b** c", FoundryHtml.toMarkdown("a<strong> b </strong>c"));
    }

    @Test
    void dropsAnEmptyEmphasisTag() {
        assertEquals("ab", FoundryHtml.toMarkdown("a<strong>   </strong>b"));
    }

    @Test
    void escapesAMarkerCharacterInTheTextOfAnEmphasis() {
        assertEquals("**2 \\* 3 \\*\\* 4**", FoundryHtml.toMarkdown("<b>2 * 3 ** 4</b>"));
        assertEquals("*a\\*b*", FoundryHtml.toMarkdown("<i>a*b</i>"));
        assertEquals("__a\\_\\_b__", FoundryHtml.toMarkdown("<u>a__b</u>"));
        assertEquals("~~a\\~\\~b~~", FoundryHtml.toMarkdown("<s>a~~b</s>"));
        assertEquals("**Sword \\*1**", FoundryHtml.toMarkdown("<span class=\"title\">Sword *1</span>"));
        assertEquals("**a\\*b**", FoundryHtml.toMarkdown("<b><span>a*b</span></b>"));
        // A backslash at the end would escape the marker, thus it gets an escape also.
        assertEquals("**C:\\\\dir\\\\**", FoundryHtml.toMarkdown("<b>C:\\dir\\</b>"));
    }

    @Test
    void escapesOneUnderscoreOrOneTildeOnlyWhereItCanBeAHalfOfAMarker() {
        // In the middle of a text, one character is no half of a marker.
        assertEquals("__snake_case__", FoundryHtml.toMarkdown("<u>snake_case</u>"));
        assertEquals("__https://example.com/my_page_one__",
            FoundryHtml.toMarkdown("<u>https://example.com/my_page_one</u>"));
        assertEquals("~~about ~5 ft~~", FoundryHtml.toMarkdown("<s>about ~5 ft</s>"));
        // At an end of a text, the character can be beside a marker or beside the next text.
        assertEquals("__\\_a\\___", FoundryHtml.toMarkdown("<u>_a_</u>"));
        assertEquals("~~a\\~~~", FoundryHtml.toMarkdown("<s>a~</s>"));
        assertEquals("__a\\_\\_b__", FoundryHtml.toMarkdown("<u>a_<img src=\"x.png\">_b</u>"));
        assertEquals("__\\___", FoundryHtml.toMarkdown("<u>_</u>"));
        // Three in a row: each of them has the same character beside it.
        assertEquals("__a\\_\\_\\_b__", FoundryHtml.toMarkdown("<u>a___b</u>"));
        // An asterisk is a marker alone, thus each asterisk gets a backslash.
        assertEquals("**a\\*b**", FoundryHtml.toMarkdown("<b>a*b</b>"));
    }

    @Test
    void keepsTheMarkersOfAnEmphasisInsideAnEmphasis() {
        assertEquals("**a *b\\*c***", FoundryHtml.toMarkdown("<b>a <i>b*c</i></b>"));
        assertEquals("**a __b\\*c\\_\\_d__**", FoundryHtml.toMarkdown("<b>a <u>b*c__d</u></b>"));
        assertEquals("*a __b\\*c__*", FoundryHtml.toMarkdown("<i>a <u>b*c</u></i>"));
    }

    @Test
    void escapesNoTextOutsideAnEmphasis() {
        assertEquals("2 * 3 _ 4 ~~ 5 \\ **b**", FoundryHtml.toMarkdown("2 * 3 _ 4 ~~ 5 \\ <b>b</b>"));
        assertEquals("__a*b__ and **a_b**", FoundryHtml.toMarkdown("<u>a*b</u> and <b>a_b</b>"));
    }

    @Test
    void writesCodeTextWithABacktickAsEscapedPlainText() {
        assertEquals("`a*b\\c`", FoundryHtml.toMarkdown("<code>a*b\\c</code>"));
        assertEquals("x a\\`b y", FoundryHtml.toMarkdown("x <code>a`b</code> y"));
        // Discord reads no escape inside a code marker, also when an emphasis is around it.
        assertEquals("**`a*b`**", FoundryHtml.toMarkdown("<b><code>a*b</code></b>"));
    }

    @Test
    void theCutCountsNoEscapedMarker() {
        assertEquals("**a\\*b**…", FoundryHtml.truncate("**a\\*b** cccc dddd", 12));
        assertEquals("__a\\_\\_b__…", FoundryHtml.truncate("__a\\_\\_b__ cccc dddd", 14));
    }

    @Test
    void theCutCountsAMarkerAfterAnEscapedBackslash() {
        // Two backslashes are one backslash of the text, thus the marker after them is real.
        assertEquals("**a\\\\**…", FoundryHtml.truncate("**a\\\\** cccc dddd", 12));
        assertEquals("**a\\\\\\*b**…", FoundryHtml.truncate("**a\\\\\\*b** cccc dddd", 15));
    }

    @Test
    void theCutLeavesNoBackslashWithoutItsCharacter() {
        String word = "a".repeat(23);

        assertEquals("a…", FoundryHtml.truncate("a\\*b", 3));
        assertEquals(word + "…", FoundryHtml.toPlainLine("<b>" + word + "*b*c*d*e*f*g</b>", 27));
        // Two backslashes are one backslash of the text, thus the two stay.
        assertEquals("a\\\\…", FoundryHtml.truncate("a\\\\bcd", 4));
    }

    @Test
    void makesAHeadingBold() {
        assertEquals("**Loot**\n\nA rope.",
            FoundryHtml.toMarkdown("<h3>Loot</h3><p>A rope.</p>"));
    }

    @Test
    void escapesAnAsteriskInAHeadingInACardTitleAndInARollTotal() {
        assertEquals("**Level 2 \\*\\* damage**", FoundryHtml.toMarkdown("<h2>Level 2 ** damage</h2>"));
        assertEquals("**a\\\\ *b\\*c***", FoundryHtml.toMarkdown("<h3>a\\ <i>b*c</i></h3>"));
        assertEquals("**Sword \\*1\\\\** — Weapon\nA blade.", FoundryHtml.toMarkdown(
            "<div class=\"chat-card\"><span class=\"title\">Sword *1\\</span>"
                + "<span class=\"subtitle\">Weapon</span><div class=\"card-content\">A blade.</div></div>"));
        assertEquals("**7\\***", FoundryHtml.toMarkdown(
            "<div class=\"dice-roll\"><h4 class=\"dice-total\">7*</h4></div>"));
        assertEquals("1d6 * 2 = **7\\***", FoundryHtml.toMarkdown(
            "<div class=\"dice-roll\"><div class=\"dice-formula\">1d6 * 2</div>"
                + "<h4 class=\"dice-total\">7*</h4></div>"));
    }

    @Test
    void makesATitleClassBold() {
        assertEquals("**Savage Attacks**",
            FoundryHtml.toMarkdown("<span class=\"title\">Savage Attacks</span>"));
    }

    // Lists

    @Test
    void rendersAListAsBullets() {
        assertEquals("- Rope\n- Torch",
            FoundryHtml.toMarkdown("<ul><li>Rope</li><li>Torch</li></ul>"));
    }

    @Test
    void numbersAnOrderedList() {
        assertEquals("1. First\n2. Second",
            FoundryHtml.toMarkdown("<ol><li>First</li><li>Second</li></ol>"));
    }

    @Test
    void movesANestedListToTheRight() {
        String html = """
            <ul>
              <li>Pack
                <ul><li>Rope<ul><li>Silk</li></ul></li><li>Torch</li></ul>
              </li>
              <li>Sword</li>
            </ul>""";

        assertEquals("""
            - Pack
              - Rope
                - Silk
              - Torch
            - Sword""", FoundryHtml.toMarkdown(html));
    }

    @Test
    void rendersTheRollTableDrawOfTheRealWorld() {
        String html = """
            <div class="table-draw" data-table-id="G98zkYFTpx72PrBM">
                <div class="table-description">Everything you need to go on an adventure</div>
                <ul class="table-results">
                    <li class="flexrow" data-result-id>
                        <img src="icons/weapons/sickles/sickle-hooked-wood.webp" />
                        <a class="content-link" draggable="true" data-link data-uuid="Compendium.dnd5e.items.Item.tfDxZIKDpOkz6pbx" data-id="tfDxZIKDpOkz6pbx" data-type="Item" data-pack="dnd5e.items" data-tooltip="Loot Item"><i class="fa-solid fa-suitcase" inert></i>Grappling Hook</a>
                    </li>
                </ul>
            </div>""";

        assertEquals("Everything you need to go on an adventure\n- Grappling Hook",
            FoundryHtml.toMarkdown(html));
    }

    @Test
    void rendersTheRollBlockOfTheRealWorldAsOneLine() {
        String html = """
            <div class="dice-roll" data-action="expandRoll">
            <div class="dice-result">
                <div class="dice-formula">1d108</div>
                <div class="dice-tooltip-collapser">
            <div class="dice-tooltip">
                <section class="tooltip-part">
                    <div class="dice">
                        <ol class="dice-rolls"><li class="roll die d108">26</li></ol>
                        <div class="total"><span class="label"></span><span class="value">26</span></div>
                    </div>
                </section>
            </div>
            </div>
                <h4 class="dice-total">26</h4>
            </div>
            </div>""";

        assertEquals("1d108 = **26**", FoundryHtml.toMarkdown(html));
    }

    @Test
    void keepsARollBlockThatShowsOnlyATotal() {
        assertEquals("**18**",
            FoundryHtml.toMarkdown("<div class=\"dice-roll\"><h4 class=\"dice-total\">18</h4></div>"));
    }

    @Test
    void rendersATableRowWithSeparators() {
        assertEquals("d20 | Result\n1 | You fall",
            FoundryHtml.toMarkdown(
                "<table><tr><th>d20</th><th>Result</th></tr><tr><td>1</td><td>You fall</td></tr></table>"));
    }

    @Test
    void rendersABlockquote() {
        assertEquals("> The door creaks.",
            FoundryHtml.toMarkdown("<blockquote><p>The door creaks.</p></blockquote>"));
    }

    // Entities

    @Test
    void decodesTheNamedEntities() {
        assertEquals("Tom & Jerry \"say\" <hi> 'now'",
            FoundryHtml.toMarkdown("Tom &amp; Jerry &quot;say&quot; &lt;hi&gt; &apos;now&apos;"));
    }

    @Test
    void turnsANonBreakingSpaceIntoAPlainSpace() {
        assertEquals("10 ft. reach",
            FoundryHtml.toMarkdown("<p>10&nbsp;ft.&nbsp;&nbsp;reach</p>"));
    }

    @Test
    void decodesTheNumericEntities() {
        assertEquals("A—B…C·D",
            FoundryHtml.toMarkdown("A&#8212;B&#x2026;C&#183;D"));
    }

    @Test
    void keepsAnUnknownEntityAsItIs() {
        assertEquals("100 &fake; done", FoundryHtml.toMarkdown("100 &fake; done"));
    }

    @Test
    void keepsTheTextOfAnEntityThatDecodesToATag() {
        assertEquals("before <script> after",
            FoundryHtml.toMarkdown("before &lt;script&gt; after"));
    }

    @Test
    void removesRealMarkupThatSitsBesideAnEscapedTag() {
        assertEquals("<b> is bold",
            FoundryHtml.toMarkdown("<span>&lt;b&gt; is bold</span>"));
    }

    // Inline rolls and enrichers

    @Test
    void showsTheFormulaOfAnInlineRoll() {
        assertEquals("Roll 1d20 to open it.",
            FoundryHtml.toMarkdown("<p>Roll [[/r 1d20]] to open it.</p>"));
    }

    @Test
    void prefersTheLabelOfAnInlineRoll() {
        assertEquals("Roll Athletics now.",
            FoundryHtml.toMarkdown("<p>Roll [[/r 1d20 + 5]]{Athletics} now.</p>"));
    }

    @Test
    void keepsTheFormulaOfABareInlineRoll() {
        assertEquals("Deal 2d6 + 3 damage.",
            FoundryHtml.toMarkdown("Deal [[2d6 + 3]] damage."));
    }

    @Test
    void showsTheLabelOfAUuidEnricher() {
        assertEquals("Give it to Bob.",
            FoundryHtml.toMarkdown("<p>Give it to @UUID[Actor.abc123]{Bob}.</p>"));
    }

    @Test
    void showsTheLabelOfACompendiumEnricher() {
        assertEquals("See Grappling Hook.",
            FoundryHtml.toMarkdown("See @Compendium[dnd5e.items.tfDxZIKDpOkz6pbx]{Grappling Hook}."));
    }

    @Test
    void dropsAnEnricherReferenceThatIsOnlyAnId() {
        assertEquals("Take .",
            FoundryHtml.toMarkdown("Take @UUID[Compendium.dnd5e.items.Item.tfDxZIKDpOkz6pbx]."));
    }

    @Test
    void showsTheConditionOfAReferenceEnricher() {
        assertEquals("The target is prone.",
            FoundryHtml.toMarkdown("The target is &Reference[condition=prone]."));
    }

    @Test
    void keepsAnInlineRollInsideAnEnrichedLink() {
        assertEquals("**Fireball** deals 8d6 fire damage.",
            FoundryHtml.toMarkdown(
                "<p><strong>Fireball</strong> deals [[/r 8d6]]{8d6} fire damage.</p>"));
    }

    // Broken markup

    @Test
    void readsAnUnclosedTag() {
        assertEquals("Bold text\n\nmore",
            FoundryHtml.toMarkdown("<div><strong>Bold text<p>more"));
    }

    @Test
    void ignoresACloseTagThatMatchesNoOpenTag() {
        assertEquals("hello there", FoundryHtml.toMarkdown("hello</span></div> there"));
    }

    @Test
    void keepsABareAngleBracketAsText() {
        assertEquals("3 < 5 and 7 > 2", FoundryHtml.toMarkdown("3 < 5 and 7 > 2"));
    }

    @Test
    void keepsAnUnterminatedTagAsText() {
        assertEquals("open <div class=\"x", FoundryHtml.toMarkdown("open <div class=\"x"));
    }

    @Test
    void readsAGreaterThanSignInsideAnAttribute() {
        assertEquals("hi", FoundryHtml.toMarkdown("<div data-x=\"a > b\">hi</div>"));
    }

    @Test
    void dropsAComment() {
        assertEquals("ab", FoundryHtml.toMarkdown("a<!-- note <div> -->b"));
    }

    @Test
    void dropsTheBodyOfAScriptTag() {
        assertEquals("safe", FoundryHtml.toMarkdown("<script>alert('x')</script>safe"));
    }

    @Test
    void readsAnUppercaseTag() {
        assertEquals("**Loud**", FoundryHtml.toMarkdown("<STRONG>Loud</STRONG>"));
    }

    @Test
    void readsASelfClosingTag() {
        assertEquals("a\nb", FoundryHtml.toMarkdown("a<br/>b"));
    }

    // Empty input

    @Test
    void returnsAnEmptyStringForEmptyInput() {
        assertEquals("", FoundryHtml.toMarkdown(null));
        assertEquals("", FoundryHtml.toMarkdown(""));
        assertEquals("", FoundryHtml.toMarkdown("   \n  "));
    }

    @Test
    void returnsAnEmptyStringForMarkupThatHasNoText() {
        assertEquals("", FoundryHtml.toMarkdown("<div><img src=\"x.webp\" /><i class=\"fas fa-dice\"></i></div>"));
    }

    // Truncation

    @Test
    void leavesShortTextAlone() {
        assertEquals("short", FoundryHtml.truncate("short", 100));
    }

    @Test
    void cutsOnAWordBoundary() {
        assertEquals("one two…", FoundryHtml.truncate("one two three", 10));
    }

    @Test
    void cutsInsideAWordThatIsTooLongForABoundary() {
        assertEquals("aaaaaaaaa…", FoundryHtml.truncate("aaaaaaaaaaaaaaaaaaaa", 10));
    }

    @Test
    void keepsTheDescriptionInsideTheDiscordLimit() {
        String html = "<p>" + "word ".repeat(2000) + "</p>";

        String out = FoundryHtml.toDescription(html);

        assertTrue(out.length() <= FoundryHtml.DESCRIPTION_LIMIT, "length " + out.length());
        assertTrue(out.endsWith("word…"), "ends on a word: " + out.substring(out.length() - 20));
    }

    @Test
    void keepsTheFieldInsideTheDiscordLimit() {
        String out = FoundryHtml.toField("<p>" + "word ".repeat(600) + "</p>");

        assertTrue(out.length() <= FoundryHtml.FIELD_LIMIT, "length " + out.length());
        assertTrue(out.endsWith("…"));
    }

    @Test
    void removesABoldMarkerThatTheCutLeftAlone() {
        String out = FoundryHtml.truncate("**Savage Attacks** and a very long tail here", 12);

        assertEquals("Savage…", out);
    }

    @Test
    void keepsAPairOfBoldMarkers() {
        assertEquals("**Savage**…", FoundryHtml.truncate("**Savage** Attacks and more", 14));
    }

    @Test
    void returnsAnEmptyStringForANonPositiveLimit() {
        assertEquals("", FoundryHtml.truncate("text", 0));
        assertEquals("", FoundryHtml.truncate(null, 10));
    }

    // One line

    @Test
    void joinsTheLinesOfAHistoryRow() {
        assertEquals("**Savage Attacks** — Feature · When you score a critical…",
            FoundryHtml.toPlainLine(DND5E_ITEM_CARD, 57));
    }

    @Test
    void dropsTheBulletMarksFromAHistoryRow() {
        assertEquals("Pack · Rope · Sword",
            FoundryHtml.toPlainLine("<ul><li>Pack<ul><li>Rope</li></ul></li><li>Sword</li></ul>", 100));
    }

    @Test
    void returnsAnEmptyStringWhenAHistoryRowHasNoText() {
        assertEquals("", FoundryHtml.toPlainLine("<img src=\"x.webp\" />", 100));
    }

    // Escape for Foundry

    @Test
    void escapesAnImageTagSoItArrivesAsText() {
        String escaped = FoundryHtml.escape("<img src=x onerror=alert(1)>");

        assertEquals("&lt;img src=x onerror=alert(1)&gt;", escaped);
        assertFalse(escaped.contains("<"));
        assertEquals("<img src=x onerror=alert(1)>", FoundryHtml.toMarkdown(escaped));
    }

    @Test
    void escapesEachHtmlCharacterOnce() {
        assertEquals("&amp;lt; &quot;a&quot; &#39;b&#39; &lt;&gt;", FoundryHtml.escape("&lt; \"a\" 'b' <>"));
    }

    @Test
    void keepsTextWithNoHtmlCharacter() {
        assertEquals("Hello *world*", FoundryHtml.escape("Hello *world*"));
        assertEquals("", FoundryHtml.escape(null));
    }

    @Test
    void echoKeyMatchesTheContentThatFoundryStores() {
        // Foundry cleans the HTML of a new chat message: the quote entities become plain
        // characters, and the angle brackets and the ampersand stay escaped.
        String sent = FoundryHtml.escape("don't \"x\" & <b>");
        String stored = "don't \"x\" &amp; &lt;b&gt;";

        assertEquals(FoundryHtml.echoKey(stored), FoundryHtml.echoKey(sent));
        assertEquals("", FoundryHtml.echoKey(null));
    }

    // Hostile input

    /** A generous limit. The conversion of each input below takes some milliseconds. */
    private static final Duration LIMIT = Duration.ofSeconds(5);

    private static void assertFast(String name, String html) {
        assertTimeoutPreemptively(LIMIT, () -> FoundryHtml.convert(html), name);
    }

    @Test
    void aTagStartWithNoEndTakesLinearTime() {
        assertFast("300 kB of open tags", "<a ".repeat(100_000));
        assertFast("an open quote in each tag", "<a title=\"".repeat(30_000));
        assertFast("a closed quote pair in each tag, then one quoted end",
            "<a \"\"".repeat(60_000) + "\">");
    }

    @Test
    void aCloseTagWithNoOpenTagTakesLinearTime() {
        assertFast("open tags, then close tags of another name",
            "<a>".repeat(100_000) + "</em>".repeat(100_000));
        assertEquals("**a** b", FoundryHtml.toMarkdown("<b>a</i></b></b> b"));
        assertEquals("***a***\nb", FoundryHtml.toMarkdown("<div><b><i>a</div></b> b"));
    }

    @Test
    void aTagEndInsideAQuoteStillEndsNoTag() {
        assertEquals("x", FoundryHtml.toMarkdown("<a title='>' href=\">\">x</a>"));
        assertEquals("x", FoundryHtml.toMarkdown("<a title=\"it's\">x</a>"));
    }

    @Test
    void anInlineRollOrAnEnricherWithNoEndTakesLinearTime() {
        assertFast("1 MB of roll starts, then one end", "[[".repeat(500_000) + "]]");
        assertFast("roll labels with no end", "[[1d6]]{".repeat(40_000));
        assertFast("enricher labels with no end", "@UUID[x]{".repeat(35_000));
    }

    @Test
    void anInlineRollAboveTheLengthLimitStaysAsItIs() {
        String most = "9".repeat(300);

        assertEquals("Roll " + most + " now", FoundryHtml.toMarkdown("Roll [[" + most + "]] now"));
        assertEquals("Roll [[9" + most + "]] now", FoundryHtml.toMarkdown("Roll [[9" + most + "]] now"));
        assertEquals("Roll " + most + " now", FoundryHtml.toMarkdown("Roll [[/r 1d6]]{" + most + "} now"));
        assertEquals("Roll 1d6{9" + most + "} now", FoundryHtml.toMarkdown("Roll [[/r 1d6]]{9" + most + "} now"));
        assertEquals("See " + most + " now", FoundryHtml.toMarkdown("See @UUID[Actor.abc]{" + most + "} now"));
        assertEquals("See abc{9" + most + "} now", FoundryHtml.toMarkdown("See @UUID[Actor.abc]{9" + most + "} now"));
    }

    @Test
    void manyRollStartsBeforeOneFarEndTakeLinearTime() {
        // The writer stops at its limit, thus only a direct call gives the step this much text.
        String starts = "[[\n".repeat(300_000) + "]]";

        assertEquals(starts, assertTimeoutPreemptively(LIMIT, () -> FoundryHtml.resolveInlineRolls(starts)));
    }

    @Test
    void manyScriptBlocksTakeLinearTime() {
        assertFast("600 kB of script blocks", "<script>x</script>".repeat(35_000));
        assertEquals("a b", FoundryHtml.toMarkdown("a <SCRIPT>x</Script >b<style>y"));
    }

    @Test
    void readsNoMoreThanTheInputLimit() {
        String comment = "<!--" + "x".repeat(FoundryHtml.MAX_INPUT) + "-->";

        assertEquals("ab…", FoundryHtml.toMarkdown("ab" + comment + "tail"));
        assertEquals("", FoundryHtml.toMarkdown(comment + "tail"));
    }

    @Test
    void theTreeStopsAtTheNodeLimit() {
        String most = "<i></i>".repeat(FoundryHtml.MAX_NODES - 1);

        // The text is the last node that the tree has room for.
        assertEquals("tail", FoundryHtml.convert(most + "tail"));
        assertEquals("a…", FoundryHtml.convert("a" + most + "tail"));
        assertEquals("a…", FoundryHtml.convert("a" + most + "<p>tail</p>"));
        // A close tag adds no node, thus the result is complete and has no ellipsis.
        assertEquals("a", FoundryHtml.convert("a" + most + "</p>"));
    }

    @Test
    void aSecretBlockAtTheNodeLimitStaysOut() {
        String secret = "<section class=\"secret\">GM<p>notes</p>more</section>";
        String most = "<i></i>".repeat(FoundryHtml.MAX_NODES - 2);

        // The block gives no node, thus the text after it is the last node.
        assertEquals("ab…", FoundryHtml.convert("a" + most + secret + "b<p>tail</p>"));
        assertEquals("a…", FoundryHtml.convert("a" + most + "<i></i>" + secret + "tail"));
        assertEquals("a", FoundryHtml.convert("a" + most + "<i></i>" + secret.replace("</section>", "") + "tail"));
    }

    @Test
    void oneConversionOfShortTagsAtTheInputLimitAllocatesLittleMemory() {
        // The tree is the largest part of a conversion. The memory that a conversion holds
        // is not more than the memory that its thread allocates, and the count of the JVM
        // for that is exact. With the node limit, each of these inputs allocates less than
        // 20 MB. Without it, each of them allocates more than 40 MB.
        com.sun.management.ThreadMXBean threads =
            (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        for (String tag : new String[] {"<td>x", "<i>", "<b>x</b>", "x</i>"}) {
            String html = tag.repeat(FoundryHtml.MAX_INPUT / tag.length());
            long before = threads.getCurrentThreadAllocatedBytes();
            FoundryHtml.toDescription(html);
            long allocated = threads.getCurrentThreadAllocatedBytes() - before;

            assertTrue(allocated < 30_000_000, tag + " allocates " + allocated + " bytes");
        }
    }

    @Test
    void aTagWithAVeryLongClassListIsASecretBlock() {
        String names = "a ".repeat(FoundryHtml.MAX_CLASS_VALUE);

        // The word "secret" can be after the part that the reader reads.
        assertEquals("open", FoundryHtml.convert("<p class=\"" + names + "secret\">GM</p>open"));
        assertEquals("open", FoundryHtml.convert("<p class=\"" + names + "\">text</p>open"));
        assertEquals("text\n\nopen",
            FoundryHtml.convert("<p class=\"" + "a ".repeat(FoundryHtml.MAX_CLASS_VALUE / 2) + "\">text</p>open"));
    }

    @Test
    void oneConversionOfLongClassListsAllocatesLittleMemory() {
        com.sun.management.ThreadMXBean threads =
            (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        String oneTag = "<p class=\"" + "A ".repeat(FoundryHtml.MAX_INPUT / 2 - 20) + "\">x</p>";
        String manyTags = ("<p class=\"" + "A ".repeat(2000) + "\">x</p>").repeat(FoundryHtml.MAX_INPUT / 4020);
        for (String html : new String[] {oneTag, manyTags}) {
            long before = threads.getCurrentThreadAllocatedBytes();
            FoundryHtml.toDescription(html);
            long allocated = threads.getCurrentThreadAllocatedBytes() - before;

            assertTrue(allocated < 30_000_000, "a class list allocates " + allocated + " bytes");
        }
    }

    @Test
    void aLongTagHidesNoTextAfterIt() {
        String image = "<img src=\"data:image/png;base64," + "A".repeat(80_000) + "\">";

        assertEquals("The page text.", FoundryHtml.toDescription(image + "<p>The page text.</p>"));
        assertEquals("Intro\n\nThe page text.",
            FoundryHtml.toDescription("<p>Intro</p>" + image + "<p>The page text.</p>"));
    }

    @Test
    void aBareAngleBracketHidesNoTextAfterIt() {
        String out = FoundryHtml.toDescription("I <3 this " + "word ".repeat(12_000));

        assertTrue(out.startsWith("I <3 this word word"), "the start: " + out.substring(0, 30));
        assertTrue(out.length() > FoundryHtml.DESCRIPTION_LIMIT - 10, "length: " + out.length());
    }

    @Test
    void aLongSecretBlockHidesNoOpenTextAfterIt() {
        String secret = "<section class=\"secret\">" + "<p>The butler did it</p>".repeat(3_000) + "</section>";

        assertEquals("Open\n\nAfter", FoundryHtml.toDescription("<p>Open</p>" + secret + "<p>After</p>"));
    }

    @Test
    void aDeclarationStartWithNoEndTakesLinearTime() {
        // A search for the end from each start reads the tail one time for each start. The
        // tail makes that time about 40 s, and a pass takes less than 1 s.
        String tail = "x".repeat(4_000_000);

        assertFast("1 MB of declaration starts", "<!".repeat(500_000) + tail);
        assertFast("1 MB of instruction starts", "<?".repeat(500_000) + tail);
        assertEquals("a b", FoundryHtml.toMarkdown("a <!DOCTYPE html>b"));
        assertEquals("a <! b", FoundryHtml.toMarkdown("a <!-- x --><! b"));
    }

    @Test
    void theInputCutAndTheWriterCutKeepACharacterWhole() {
        String dice = "🎲";
        String comment = "<!--" + "x".repeat(FoundryHtml.MAX_INPUT - 9) + "-->";

        // The input limit is between the two halves of the character.
        assertEquals("a…", FoundryHtml.toMarkdown("a" + comment + dice + "tail"));
        assertEquals("a" + dice + "…", FoundryHtml.toMarkdown("a" + comment.replaceFirst("x", "") + dice + "tail"));
        // The writer limit is between the two halves of the character.
        String most = "x".repeat(FoundryHtml.MAX_OUTPUT - 1);
        assertEquals(most + "…", FoundryHtml.convert(most + dice + "tail"));
        assertEquals(most.substring(1) + dice + "…", FoundryHtml.convert(most.substring(1) + dice + "tail"));
    }

    @Test
    void theCutLeavesNoHalfTag() {
        // The comment gives no text, thus the result shows what the cut does to the tag.
        String comment = "<!--" + "x".repeat(FoundryHtml.MAX_INPUT - 14) + "-->";
        String html = comment + "ab<a href=\"https://example.com\">link</a>";

        assertEquals("ab…", FoundryHtml.toMarkdown(html));
    }

    // Nested lists and quotes

    @Test
    void nestedListsAndQuotesTakeLinearTime() {
        for (int size : new int[] {5_000, 20_000, 49_000}) {
            assertFast("one list level for each item, " + size, "<ul><li>x".repeat(size / 9));
            assertFast("99 list levels, then lines, " + size,
                "<ul><li>".repeat(99) + "x<br>".repeat((size - 800) / 5));
            assertFast("one quote level for each line, " + size, "<blockquote>x<br>y".repeat(size / 18));
            assertFast("199 quote levels, then lines, " + size,
                "<blockquote>".repeat(199) + "x<br>".repeat((size - 2400) / 5));
        }
        assertFast("one heading level for each line", "<h1>x<br>".repeat(5_000));
    }

    @Test
    void aLongRunOfSpacesInALineTakesLinearTime() {
        String spaces = " ".repeat(300_000);

        assertEquals("a\n  b\n\nc", FoundryHtml.normalize("a  \t\n  b \n\n\n\nc \t "));
        assertEquals("x\n" + spaces + "y",
            assertTimeoutPreemptively(LIMIT, () -> FoundryHtml.normalize("x\n" + spaces + "y" + spaces)));
    }

    @Test
    void aNestedListStopsItsIndentAtFiveLevels() {
        StringBuilder html = new StringBuilder();
        for (int level = 1; level <= 7; level++) html.append("<ul><li>L").append(level).append("<br>more");

        assertEquals("""
            - L1
              more
              - L2
                more
                - L3
                  more
                  - L4
                    more
                    - L5
                      more
                      - L6
                      more
                      - L7
                      more""", FoundryHtml.toMarkdown(html.toString()));
    }

    @Test
    void aBlockInsideAListItemGetsTheIndentOfTheItem() {
        assertEquals("- a\n  - b\n\n    > c\n    > d\n\n    e",
            FoundryHtml.toMarkdown("<ul><li>a<ul><li>b<blockquote>c<br>d</blockquote>e</li></ul></li></ul>"));
        assertEquals("> - a\n> b\n> - c",
            FoundryHtml.toMarkdown("<blockquote><ul><li>a<br>b</li><li>c</li></ul></blockquote>"));
    }

    @Test
    void theTreeStopsAtTheDepthLimit() {
        // A list level is two elements. An element at the limit holds no content, thus the
        // text of the deeper levels goes into the level above it.
        assertEquals("- ".repeat(FoundryHtml.MAX_DEPTH / 2 - 1) + "x", FoundryHtml.convert("<ul><li>".repeat(99) + "x"));
        assertTrue(FoundryHtml.MAX_DEPTH <= 40, "each level copies the text one time");
    }

    @Test
    void theWriterStopsAtItsLimit() {
        int most = FoundryHtml.MAX_OUTPUT + 1;

        String paragraphs = FoundryHtml.convert("<p>word</p>".repeat(100_000));
        assertTrue(paragraphs.length() <= most, "length: " + paragraphs.length());
        assertTrue(paragraphs.endsWith("word…"), "the end: " + paragraphs.substring(paragraphs.length() - 20));

        String lists = FoundryHtml.convert("<ul><li>".repeat(20) + "x<br>".repeat(100_000));
        assertTrue(lists.length() <= most, "length: " + lists.length());

        String quotes = FoundryHtml.convert("<blockquote>".repeat(40) + "x<br>".repeat(100_000));
        assertTrue(quotes.length() <= most, "length: " + quotes.length());
    }

    @Test
    void aFullWriterKeepsTheStartOfItsBlockAndDropsTheRest() {
        String out = FoundryHtml.convert("Start <b>" + "x".repeat(FoundryHtml.MAX_OUTPUT + 10) + "</b> tail");

        assertTrue(out.startsWith("Start xxx"), "the start: " + out.substring(0, 20));
        assertTrue(out.endsWith("x…"), "the end: " + out.substring(out.length() - 20));
        assertFalse(out.contains("*"), "the bold marker has no pair, thus it goes away");
        assertFalse(out.contains("tail"));
        assertEquals("short", FoundryHtml.convert("short"));
    }

    @Test
    void noBlockGoesInAfterAWriterIsFull() {
        // The cell loses its first and its last space, thus the row leaves room for a line
        // end and one character.
        String row = "<table><tr><td> " + "x".repeat(FoundryHtml.MAX_OUTPUT - 2) + " yyy</td></tr></table>";
        String roll = "<div class=\"dice-roll\"><span class=\"dice-total\">7</span></div>";

        assertEquals("x".repeat(FoundryHtml.MAX_OUTPUT - 2) + "…", FoundryHtml.convert(row + roll + "7"));
    }

    // Deep nesting

    @Test
    void veryDeepNestingGivesTheTextAndNoStackOverflow() {
        for (int depth : new int[] {3_000, 10_000}) {
            String open = "<div>".repeat(depth);
            // The bold marker shows that the answer comes from the parser and not from the
            // fallback, which gives plain text.
            assertEquals("**bold**\na word", FoundryHtml.convert("<b>bold</b>" + open + "a <i>word</i>"), "div " + depth);
            assertTrue(FoundryHtml.convert("<b>".repeat(depth) + "x").contains("**x**"), "b " + depth);
            assertTrue(FoundryHtml.convert("<ul><li>".repeat(depth) + "x").endsWith("- x"), "li " + depth);
            assertEquals("**t**\nx", FoundryHtml.convert("<b>t</b><div class=\"chat-card\">" + open + "x"), "card " + depth);
            assertEquals("**t**\nx", FoundryHtml.convert("<b>t</b><div class=\"dice-roll\">" + open + "x"), "roll " + depth);
        }
    }

    @Test
    void theContentBelowTheDepthLimitKeepsItsSequence() {
        int depth = FoundryHtml.MAX_DEPTH + 50;
        String deep = "<div>".repeat(depth);

        assertEquals("a b c", FoundryHtml.toMarkdown(deep + "a <b>b</b> c"));
        assertEquals("in\n\nout", FoundryHtml.toMarkdown(deep + "<p>in</p>" + "</div>".repeat(depth) + "<p>out</p>"));
    }

    // Secret blocks

    private static final String PAGE =
        "<p>Open</p><section class=\"secret\" id=\"secret-1\"><p>The butler did it</p></section><p>After</p>";

    @Test
    void dropsAnUnrevealedSecretBlock() {
        assertEquals("Open\n\nAfter", FoundryHtml.toMarkdown(PAGE));
        assertEquals("Open\n\nAfter", FoundryHtml.toDescription(PAGE));
        assertEquals("Open · After", FoundryHtml.toPlainLine(PAGE, 100));
        assertEquals("Open\n\nAfter", FoundryHtml.toDescription(PAGE, false));
    }

    @Test
    void keepsASecretBlockOnlyForACallerThatAsks() {
        assertEquals("Open\n\nThe butler did it\n\nAfter", FoundryHtml.toDescription(PAGE, true));
    }

    @Test
    void keepsARevealedSecretBlock() {
        assertEquals("Open\n\nShown",
            FoundryHtml.toMarkdown("<p>Open</p><section class=\"secret revealed\"><p>Shown</p></section>"));
    }

    @Test
    void dropsASecretBlockInEachSpelling() {
        for (String open : new String[] {
            "<section class='secret'>", "<SECTION CLASS=\"Secret\">", "<div class=secret>",
            "<section id=\"a>b\" class=\"x secret y\">", "<section class=\"&#115;ecret\">",
            "<section class=\"secret\"><section class=\"secret revealed\">"}) {
            String out = FoundryHtml.toMarkdown("Open " + open + "<p>hidden <b>word</b></p></section> After");
            assertFalse(out.contains("hidden") || out.contains("word"), open + " gave: " + out);
            assertTrue(out.startsWith("Open"), open + " gave: " + out);
        }
    }

    @Test
    void readsTheAttributesOfASecretTagAsABrowserDoes() {
        for (String open : new String[] {
            "<section id=\"a\"class=\"secret\">", "<section/class=\"secret\">", "<section\nclass = \"secret\" >",
            "<section title=\" class='x' \" class=\"secret\">", "<section title=don't class=\"secret\">",
            "<section title=x\"y class=\"secret\">", "<section title=\"a>b\" class='secret'>",
            "<section class=\"secret\"/>", "<section class=\"secret REVEALED\">",
            "<section class=\"secret\" class=\"revealed\">", "<section class=\"secret\" revealed>"}) {
            assertEquals("Open After",
                FoundryHtml.toMarkdown("Open " + open + "<p>hidden <b>word</b></p></section> After"), open);
        }
        // A browser reads no class "secret" in these tags.
        for (String open : new String[] {
            "<section class=\"x\" class=\"secret\">", "<section data-class=\"secret\">",
            "<section title=\"class=secret\">"}) {
            assertEquals("Open\nshown\nAfter", FoundryHtml.toMarkdown("Open " + open + "shown</section> After"), open);
        }
        // The class name of this tag is "secret/".
        assertEquals("Open\nshown After", FoundryHtml.toMarkdown("Open <section class=secret/>shown</section> After"));
    }

    @Test
    void aVoidTagWithTheSecretClassOpensNoBlock() {
        // A void tag has no content and no close tag, thus the text after it is open.
        assertEquals("text", FoundryHtml.toMarkdown("<br class=\"secret\">text"));
        assertEquals("ab", FoundryHtml.toMarkdown("a<hr class=\"secret\">b"));
        assertEquals("text", FoundryHtml.toMarkdown("<img class=\"secret\" src=\"x.png\">text"));
    }

    @Test
    void theRestOfATagNameIsNoAttribute() {
        // A browser reads ".x=" as a part of the tag name, thus "class" is the first attribute.
        assertEquals("open", FoundryHtml.toMarkdown("<section.x= class=\"secret\">GM</section>open"));
        assertEquals("open", FoundryHtml.toMarkdown("<section.x class=\"secret\">GM</section>open"));
    }

    @Test
    void aQuoteMarkStartsAValueOnlyAfterAnEqualsSign() {
        assertEquals("x y", FoundryHtml.toMarkdown("<a title=don't>x</a> y"));
        assertEquals("a **bold**", FoundryHtml.toMarkdown("a <b title=x\"y>bold</b>"));
        assertEquals("x y", FoundryHtml.toMarkdown("<a title = '>' data-x=\"it's >\">x</a> y"));
    }

    @Test
    void onlyItsOwnCloseTagEndsASecretBlock() {
        String open = "Open <section class=\"secret\">A";

        assertEquals("Open **After**", FoundryHtml.toMarkdown("Open <b><section class=\"secret\">A</b>B</section> After"));
        assertEquals("Open\n\nAfter", FoundryHtml.toMarkdown("Open <p><section class=\"secret\">A</p>B</section> After"));
        assertEquals("Open After", FoundryHtml.toMarkdown(open + "<section>x</section>B</section> After"));
        assertEquals("Open After", FoundryHtml.toMarkdown(open + "<textarea></section></textarea>B</section> After"));
        assertEquals("Open After", FoundryHtml.toMarkdown(open + "<title></section></title>B</section> After"));
        assertEquals("Open After", FoundryHtml.toMarkdown(open + "<script>'</section>'</script>B</section> After"));
        assertEquals("Open After", FoundryHtml.toMarkdown(open + "<!-- </section> -->B</section> After"));
        assertEquals("Open", FoundryHtml.toMarkdown(open + "<p>B"));
        assertEquals("Open", FoundryHtml.toMarkdown("Open <div><section class=\"secret\">A</div>B"));
    }

    @Test
    void aCloseTagInsideATableEndsNoSecretBlock() {
        String start = "<section class=\"secret\">";

        // A browser ignores the close tag of the block while a table is open inside the block.
        assertEquals("open", FoundryHtml.toMarkdown(
            start + "<table><tr><td>x</section>GM1</td></tr></table>GM2</section>open"));
        assertEquals("open", FoundryHtml.toMarkdown(start + "<select><option>x</section>GM1</select>GM2</section>open"));
        assertEquals("", FoundryHtml.toMarkdown(start + "<table><tr><td>x</section>GM"));
        // A section inside a cell ends with the cell, with or without its close tag.
        assertEquals("open", FoundryHtml.toMarkdown(
            start + "<table><tr><td><section>x</section></td></tr></table>GM</section>open"));
        assertEquals("open", FoundryHtml.toMarkdown(
            start + "<table><tr><td><section>x</td></tr></table>GM</section>open"));
        // A close tag of a table with no table is not one table less.
        assertEquals("open", FoundryHtml.toMarkdown(
            start + "</table><table><tr><td>x</section>GM1</td></tr></table>GM2</section>open"));
    }

    @Test
    void aCloseTagInsideRawTextEndsNoSecretBlock() {
        String start = "<section class=\"secret\">";

        for (String tag : new String[] {"xmp", "iframe", "noembed", "noframes", "noscript"}) {
            String html = start + "<" + tag + "></section>GM1</" + tag + ">GM2</section>open";
            assertEquals("open", FoundryHtml.toMarkdown(html), tag);
        }
        assertEquals("", FoundryHtml.toMarkdown(start + "<plaintext></section>GM"));
        // Outside a secret block, such a tag with no close tag hides no text after it.
        assertEquals("a b", FoundryHtml.toMarkdown("a <xmp>b"));
    }

    @Test
    void anEmptyTitleInsideAnSvgImageHidesNoTextAfterIt() {
        assertEquals("Real text",
            FoundryHtml.toMarkdown("<svg class=\"icon\"><title/><path d=\"M0 0\"/></svg><p>Real text</p>"));
        assertEquals("Real text", FoundryHtml.toMarkdown("<svg><style /></svg><p>Real text</p>"));
        assertEquals("x Real text", FoundryHtml.toMarkdown("<math><title/><mi>x</mi></math> Real text"));
        // Outside an image, a browser ignores the "/" and reads the text of the tag.
        assertEquals("a", FoundryHtml.toMarkdown("a<title/>b</title>"));
        assertEquals("a c", FoundryHtml.toMarkdown("a <svg></svg><title/>b</title>c"));
    }

    @Test
    void readsNoTagInsideATextareaOrATitle() {
        assertEquals("ab", FoundryHtml.toMarkdown("a<textarea></p><b>x</textarea>b"));
        assertEquals("ab", FoundryHtml.toMarkdown("a<title><section class=\"secret\"></title>b"));
    }

    @Test
    void theFallbackReadsTheTagOfASecretBlockAsTheParserDoes() {
        assertEquals("Open",
            FoundryHtml.stripTags("<p>Open</p><section title=\"a>b\" class=\"secret\">hidden</section>", false).strip());
        assertEquals("Open",
            FoundryHtml.stripTags("<p>Open</p><section id=\"a\"class=\"secret\">hidden</section>", false).strip());
        assertEquals("Open\nshown",
            FoundryHtml.stripTags("<p>Open</p><section title=\"class=secret\">shown</section>", false).strip());
    }

    @Test
    void aSecretBlockGivesNoCardTitleAndNoRollTotal() {
        String card = "<div class=\"chat-card\"><div class=\"secret\"><span class=\"title\">Hidden name</span></div>"
            + "<span class=\"title\">Name</span><div class=\"card-content\">Body <span class=\"secret\">hidden</span></div></div>";
        assertEquals("**Name**\nBody", FoundryHtml.toMarkdown(card));

        String roll = "<div class=\"dice-roll\"><span class=\"secret\"><span class=\"dice-total\">99</span></span>"
            + "<span class=\"dice-formula\">1d20</span></div>";
        assertEquals("1d20", FoundryHtml.toMarkdown(roll));
    }

    @Test
    void aSecretBlockBelowTheDepthLimitStaysOut() {
        String deep = "<div>".repeat(FoundryHtml.MAX_DEPTH + 50);

        assertEquals("Open After",
            FoundryHtml.toMarkdown(deep + "Open <section class=\"secret\"><p>hidden <b>word</b></p></section> After"));
    }

    @Test
    void theFallbackStopsAtTheFirstSecretBlock() {
        assertEquals("Open", FoundryHtml.stripTags(PAGE, false).strip());
        assertEquals("Open\nThe butler did it\n\nAfter", FoundryHtml.stripTags(PAGE, true).strip());
        assertEquals("Open\nShown",
            FoundryHtml.stripTags("<p>Open</p><section class=\"secret revealed\"><p>Shown</p></section>", false).strip());
    }

    @Test
    void keepsTextBetweenNumericAngleBrackets() {
        assertEquals("if a <b and c> d then", FoundryHtml.toMarkdown("<p>if a &#60;b and c&#62; d then</p>"));
        assertEquals("if a <b and c> d then", FoundryHtml.toMarkdown("<p>if a &#x3C;b and c&#x3e; d then</p>"));
    }

    @Test
    void cutsOnACodePoint() {
        String dice = "🎲";

        assertEquals("aaaa" + dice + "…", FoundryHtml.truncate("aaaa" + dice + dice + dice + dice, 8));
    }

    @Test
    void removesEachOpenMarker() {
        assertEquals("aaaa under bbbb…", FoundryHtml.truncate("aaaa __under bbbb cccc__ dddd", 18));
        assertEquals("aaaa struck bbbb…", FoundryHtml.truncate("aaaa ~~struck bbbb cccc~~ dddd", 19));
        assertEquals("aaaa code bbbb…", FoundryHtml.truncate("aaaa `code bbbb cccc` dddd", 16));
        assertEquals("**bold** slant bbbb…", FoundryHtml.truncate("**bold** *slant bbbb cccc* dddd", 22));
        assertEquals("*slant* **bold**…", FoundryHtml.truncate("*slant* **bold** and more text", 18));
    }
}
