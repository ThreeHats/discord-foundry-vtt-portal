package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.Permission;

/** Shared member stub for the Test* interaction implementations. */
record TestBotMember(String userId, boolean gm) implements BotMember {
    public String getId() { return userId; }
    public String getEffectiveName() { return userId; }
    public boolean hasPermission(Permission permission) { return gm; }
    public boolean isOwner() { return gm; }
    public BotUser getUser() {
        return new BotUser() {
            public String getId() { return userId; }
            public String getName() { return userId; }
        };
    }
}
