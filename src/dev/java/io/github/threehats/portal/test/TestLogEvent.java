package io.github.threehats.portal.test;

import io.github.threehats.portal.interaction.CaptureHook;
import java.util.List;
import java.util.stream.Collectors;

/** One capture log event, as the {@code /test/interact/log} answer gives it. */
public class TestLogEvent {
    public long seq;
    public long at;
    public String userId;
    /** "send" for a new message, "edit" for a change of the original message. */
    public String kind;
    /** Null when the handler did not set it. */
    public Boolean ephemeral;
    public List<EmbedData> embeds;
    public List<String> messages;
    public List<String> files;
    public List<ComponentData> components;
    public List<ComponentData> v2Components;

    static TestLogEvent from(CaptureHook.Event event) {
        TestLogEvent out = new TestLogEvent();
        out.seq = event.seq;
        out.at = event.at;
        out.userId = event.userId;
        out.kind = event.kind;
        out.ephemeral = event.ephemeral;
        synchronized (event.embeds) {
            out.embeds = event.embeds.stream().map(EmbedData::from).collect(Collectors.toList());
        }
        out.messages = List.copyOf(event.messages);
        out.files = List.copyOf(event.files);
        synchronized (event.components) {
            out.components = ComponentData.fromRows(List.copyOf(event.components));
        }
        synchronized (event.v2Components) {
            out.v2Components = ComponentData.fromV2(List.copyOf(event.v2Components));
        }
        return out;
    }
}
