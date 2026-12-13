package io.github.threehats.portal.interaction;

public class TestBotOption implements BotOption {
    private final String value;

    public TestBotOption(String value) { this.value = value; }

    public String getAsString() { return value; }
    public int getAsInt() { return Integer.parseInt(value); }
    public boolean getAsBoolean() { return Boolean.parseBoolean(value); }
    public BotUser getAsUser() {
        String id = value;
        return new BotUser() {
            public String getId() { return id; }
            public String getName() { return id; }
        };
    }
    public String getAsChannelId() { return value; }
}
