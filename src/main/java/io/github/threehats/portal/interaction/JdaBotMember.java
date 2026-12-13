package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Member;

public class JdaBotMember implements BotMember {
    private final Member member;

    public JdaBotMember(Member member) { this.member = member; }

    public String getId() { return member.getId(); }
    public String getEffectiveName() { return member.getEffectiveName(); }
    public boolean hasPermission(Permission permission) { return member.hasPermission(permission); }
    public boolean isOwner() { return member.isOwner(); }
    public BotUser getUser() { return new JdaBotUser(member.getUser()); }
}
