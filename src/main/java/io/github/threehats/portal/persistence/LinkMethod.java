package io.github.threehats.portal.persistence;

/** How a Discord user proved the link to a Foundry user. */
public enum LinkMethod {
    /** The user typed the code in Foundry, as the target Foundry user. */
    CODE,
    /** A Foundry GM made the link in Manage players, to a Player or Trusted Player. */
    GM,
    /**
     * The member who paired the relay chose a GM user right after the approval. The relay
     * owner approved a key with GM authority for this member, thus the bot asks for no code.
     */
    PAIRING
}
