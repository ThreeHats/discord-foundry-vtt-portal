package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.interactions.commands.OptionMapping;

public class JdaBotOption implements BotOption {
    private final OptionMapping opt;

    public JdaBotOption(OptionMapping opt) { this.opt = opt; }

    public String getAsString() { return opt.getAsString(); }
    public int getAsInt() { return opt.getAsInt(); }
    public boolean getAsBoolean() { return opt.getAsBoolean(); }
    public BotUser getAsUser() { return new JdaBotUser(opt.getAsUser()); }
    public String getAsChannelId() { return opt.getAsChannel().getId(); }
}
