package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.entities.Guild;

public class JdaBotGuild implements BotGuild {
    private final Guild guild;

    public JdaBotGuild(Guild guild) { this.guild = guild; }

    public String getId() { return guild.getId(); }
}
