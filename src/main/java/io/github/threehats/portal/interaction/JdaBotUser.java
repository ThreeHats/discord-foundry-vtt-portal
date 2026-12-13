package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.entities.User;

public class JdaBotUser implements BotUser {
    private final User user;

    public JdaBotUser(User user) { this.user = user; }

    public String getId() { return user.getId(); }
    public String getName() { return user.getName(); }
}
