package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.Permission;

public interface BotMember {
    String getId();
    String getEffectiveName();
    boolean hasPermission(Permission permission);
    boolean isOwner();
    BotUser getUser();
}
