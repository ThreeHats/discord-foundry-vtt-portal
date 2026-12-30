package io.github.threehats.portal.format;

/**
 * The answers for the states that many commands share. Each state has one text, so a reader
 * sees the same words and the same next step from every command.
 */
public final class Texts {

    private Texts() {}

    /** The interaction came from a direct message, and the command works only in a server. */
    public static final String SERVER_ONLY = "Use this command in a server.";

    /** The server has no guild row. {@link #NO_RELAY} adds the next step. */
    public static final String NOT_CONNECTED = "This server is not connected to a Foundry world yet.";

    /** The server has no guild row: nobody paired a relay. */
    public static final String NO_RELAY = NOT_CONNECTED
        + " A server admin connects one with `/settings` → Connect to relay.";

    /** The same state for a member: {@code /help} gives a member this text in place of {@link #NO_RELAY}. */
    public static final String NO_RELAY_ASK_ADMIN = NOT_CONNECTED + " Ask a server admin.";

    /** The server has a relay but no Foundry world. */
    public static final String NO_WORLD = "Your current world is unavailable. "
        + "Use `/switch-world` to choose an active world. A server admin can set the shared world in `/settings`.";

    /** The member has no verified link to a Foundry user of the current world. */
    public static final String NO_LINK_HERE = "Your Discord account has no link to a Foundry user in this world.";

    /** The next steps for a member with no verified link to this world. */
    public static final String NO_LINK = NO_LINK_HERE
        + " Run `/link` first to play here, or use `/switch-world` to choose another world. See `/help` for details.";

    /** The member has a link in this world, but the world does not have its Foundry user any more. */
    public static final String USER_GONE = "Your Foundry user is not in the world any more. "
        + "Run `/link` to link to a different Foundry user.";

    /** The form of an action did not open, because the world gave the rows of its list too late. */
    public static final String FORM_ROWS_LATE = "The world answered slowly, thus the form did not open. "
        + "Open the form again.";

    /** The caption of an offscreen scene render, which has no tokens, lighting or fog. */
    public static final String OFFSCREEN_SCENE = "Preview only: the GM is not on this scene, "
        + "thus the image has no tokens, fog or lighting.";

    /** The result of a new relay connection for the links, for a text that tells an admin to connect again. */
    private static final String NEW_CONNECTION_REMOVES_LINKS = " A new connection removes every "
        + "Foundry link of this server";

    private static final String LINK_AGAIN = ", and each member must link again.";

    /** The same fact for the admin who started a connection, before the approval. */
    public static final String APPROVAL_REMOVES_LINKS = "When you approve, the bot removes every "
        + "Foundry link of this server" + LINK_AGAIN;

    /** The relay key is gone or lacks a scope. */
    public static final String REPAIR_RELAY = "A server admin must connect the relay again with "
        + "`/settings` → Connect to relay and approve every scope." + NEW_CONNECTION_REMOVES_LINKS + LINK_AGAIN;

    /**
     * The relay key has a user binding, thus the relay would run each call as the bound user.
     *
     * @param control the label of the action that did not run
     */
    public static String keyBound(String control) {
        return "The relay key of this server is bound to a Foundry user, thus **" + control
            + "** cannot run as you. A server admin must remove the binding in the relay dashboard, "
            + "or connect the relay again with `/settings` → Connect to relay." + NEW_CONNECTION_REMOVES_LINKS
            + LINK_AGAIN;
    }

    /**
     * The same refusal for a call that has no label. The relay client gives this text to each
     * caller, thus it is one line and names no action. {@code RelayText} shows a relay text of
     * at most 300 characters, thus the last sentence is the short one.
     */
    public static final String KEY_BOUND = "The relay key of this server is bound to a Foundry user, "
        + "thus the bot sends no call to the world. A server admin must remove the binding in the "
        + "relay dashboard, or connect the relay again with `/settings` → Connect to relay."
        + NEW_CONNECTION_REMOVES_LINKS + ".";

    /** A pairing deleted the links of the previous connection. */
    public static final String LINKS_REMOVED = "The bot removed all Foundry links for the previous "
        + "connection. Each member must link again here.";

    /** A relay read that needs the Foundry world failed. */
    public static final String FOUNDRY_UNREACHABLE = "The bot could not reach Foundry. "
        + "Check that a GM is logged in to the world, then try again.";

    /**
     * The member is not a GM in Foundry, and the control is for the GM.
     *
     * @param control the label of the control, or null for a whole command
     */
    public static String notGm(String control) {
        String subject = control == null ? "This" : "**" + control + "**";
        return subject + " needs a link to a Foundry user with the Assistant GM or Game Master role. "
            + "Run `/link` with that user and type the code in Foundry.";
    }

    /**
     * The bot cannot read the current Foundry role of the linked user in time.
     *
     * @param control the label of the control, or null for a whole command
     */
    public static String roleUnknown(String control) {
        return "The bot cannot check your Foundry role now" + cannotRun(control) + ". Try again in a moment.";
    }

    /**
     * A GM made the link, and the Foundry user now has role 3 or 4, so the link stopped.
     *
     * @param control the label of the control, or null for a whole command
     */
    public static String gmLinkEnded(String control) {
        return "A GM linked your Discord account to a Foundry user that now has the Assistant GM or "
            + "Game Master role" + cannotRun(control) + ". Run `/link` and type the code in Foundry to link again.";
    }

    private static String cannotRun(String control) {
        return control == null ? "" : ", so **" + control + "** cannot run";
    }

    /**
     * The character of an old panel is deleted, or the member cannot read it any more. The
     * module gives the same answer for the two cases.
     */
    public static final String PANEL_CHARACTER_GONE = "This panel is for a character that is not in the "
        + "world any more, or that you cannot read. Open `/sheet` again.";

    /**
     * The member has a link, but the Foundry user has no character.
     *
     * @param foundryUserName the name of the linked Foundry user, or null when the bot does not know it
     */
    public static String noCharacter(String foundryUserName) {
        String user = foundryUserName == null || foundryUserName.isBlank()
            ? "Your Foundry user"
            : "Your Foundry user **" + foundryUserName + "**";
        return user + " has no character. Choose one with `/sheet` → Switch character, "
            + "or ask the GM to assign one in Foundry.";
    }

    /**
     * The sentence that echoes a value the bot refused, after the sentence that states the rule.
     * A backtick in the value would end the code span early, thus the bot removes it.
     */
    public static String gave(String value) {
        return "You gave `" + value.replace("`", "") + "`.";
    }
}
