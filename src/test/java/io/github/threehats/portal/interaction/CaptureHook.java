package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.components.MessageTopLevelComponent;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.utils.FileUpload;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** In-memory {@link BotHook} that records everything a handler emits, for the test endpoint. */
public class CaptureHook implements BotHook {
    private final List<MessageEmbed> embeds = new ArrayList<>();
    private final List<String> messages = new ArrayList<>();
    private final List<String> fileNames = new ArrayList<>();
    private final List<MessageEmbed> editedEmbeds = new ArrayList<>();
    private final List<ActionRow> components = new ArrayList<>();
    private final List<MessageTopLevelComponent> v2Components = new ArrayList<>();
    private final List<MessageTopLevelComponent> editedV2Components = new ArrayList<>();
    private final String userId;

    public CaptureHook() {
        this(null);
    }

    /** A hook that also writes each message to {@link Log}, with the user who caused it. */
    public CaptureHook(String userId) {
        this.userId = userId;
    }

    public BotHookAction sendMessageEmbeds(MessageEmbed first, MessageEmbed... rest) {
        embeds.add(first);
        Collections.addAll(embeds, rest);
        Event event = Log.add(userId, "send");
        event.embeds.add(first);
        Collections.addAll(event.embeds, rest);
        return new CapturingAction(event);
    }

    public BotHookAction sendMessage(String message) {
        messages.add(message);
        Event event = Log.add(userId, "send");
        event.messages.add(message);
        return new CapturingAction(event);
    }

    public BotHookAction sendFiles(FileUpload... files) {
        Event event = Log.add(userId, "send");
        for (FileUpload f : files) {
            fileNames.add(f.getName());
            event.files.add(save(f));
        }
        return new CapturingAction(event);
    }

    /**
     * Writes the file to a temp folder and gives "name -> path", so that a test can look at
     * an image. The name alone is the answer when the write fails.
     */
    static String save(FileUpload f) {
        try (var in = f.getData()) {
            java.nio.file.Path dir = java.nio.file.Files.createDirectories(
                java.nio.file.Path.of(System.getProperty("java.io.tmpdir"), "capture-hook"));
            java.nio.file.Path out = java.nio.file.Files.createTempFile(dir, "f", "-" + f.getName());
            // A test can look at the file while the JVM runs. After that the file has no use.
            out.toFile().deleteOnExit();
            java.nio.file.Files.copy(in, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return f.getName() + " -> " + out;
        } catch (Exception e) {
            return f.getName();
        }
    }

    @Override
    public BotHookAction editOriginalEmbeds(MessageEmbed... embeds) {
        Collections.addAll(editedEmbeds, embeds);
        Event event = Log.add(userId, "edit");
        Collections.addAll(event.embeds, embeds);
        return new CapturingAction(event);
    }

    @Override
    public BotHookAction editOriginal(List<ActionRow> rows, MessageEmbed... embeds) {
        Collections.addAll(editedEmbeds, embeds);
        if (rows != null) components.addAll(rows);
        Event event = Log.add(userId, "edit");
        Collections.addAll(event.embeds, embeds);
        if (rows != null) event.components.addAll(rows);
        return new CapturingAction(event);
    }

    /** Records the V2 tree of a new message. The hook adds no embed, so the two paths stay apart. */
    @Override
    public BotV2Action sendComponents(ComponentView view) {
        v2Components.addAll(view.components());
        Event event = Log.add(userId, "send");
        event.v2Components.addAll(view.components());
        return new CapturingV2Action(event);
    }

    /** Records the V2 tree of an edit. */
    @Override
    public BotV2Action editComponents(ComponentView view) {
        editedV2Components.addAll(view.components());
        Event event = Log.add(userId, "edit");
        event.v2Components.addAll(view.components());
        return new CapturingV2Action(event);
    }

    private final class CapturingAction implements BotHookAction {
        private final Event event;

        CapturingAction(Event event) { this.event = event; }

        public BotHookAction addEmbeds(MessageEmbed... more) {
            Collections.addAll(embeds, more);
            Collections.addAll(event.embeds, more);
            return this;
        }
        public void queue() {}
        @Override
        public BotHookAction addComponents(ActionRow... rows) {
            if (rows != null) {
                Collections.addAll(components, rows);
                Collections.addAll(event.components, rows);
            }
            return this;
        }
        @Override
        public BotHookAction setEphemeral(boolean ephemeral) {
            event.ephemeral = ephemeral;
            return this;
        }
    }

    private static final class CapturingV2Action implements BotV2Action {
        private final Event event;

        CapturingV2Action(Event event) { this.event = event; }

        public BotV2Action setEphemeral(boolean ephemeral) {
            event.ephemeral = ephemeral;
            return this;
        }
        @Override
        public BotV2Action addFiles(FileUpload... files) {
            for (FileUpload f : files) event.files.add(save(f));
            return this;
        }
        public void queue() {}
    }

    /** A reply action that writes the privacy of the reply to the log event. */
    static BotReplyAction replyAction(BotHookAction action) {
        return new BotReplyAction() {
            public BotReplyAction setEphemeral(boolean ephemeral) {
                action.setEphemeral(ephemeral);
                return this;
            }
            public void queue() {}
        };
    }

    public List<MessageEmbed> getCapturedEmbeds() { return embeds; }
    public List<String> getCapturedMessages() { return messages; }
    public List<String> getCapturedFileNames() { return fileNames; }
    public List<MessageEmbed> getCapturedEditedEmbeds() { return editedEmbeds; }
    public List<ActionRow> getCapturedComponents() { return components; }

    /**
     * The V2 tree that the handler produced last. An edit wins over a new message, which
     * matches the rule that the test endpoint uses for the embeds.
     */
    public List<MessageTopLevelComponent> getCapturedV2Components() {
        return editedV2Components.isEmpty() ? v2Components : editedV2Components;
    }

    /**
     * One message that a hook sent or edited.
     *
     * <p>{@code ephemeral} is null when the handler did not set it. An edit keeps the
     * privacy of the message that it changes.
     */
    public static final class Event {
        public final long seq;
        public final long at = System.currentTimeMillis();
        public final String userId;
        public final String kind;
        public Boolean ephemeral;
        public final List<MessageEmbed> embeds = Collections.synchronizedList(new ArrayList<>());
        public final List<String> messages = Collections.synchronizedList(new ArrayList<>());
        public final List<String> files = Collections.synchronizedList(new ArrayList<>());
        public final List<ActionRow> components = Collections.synchronizedList(new ArrayList<>());
        public final List<MessageTopLevelComponent> v2Components = Collections.synchronizedList(new ArrayList<>());

        Event(long seq, String userId, String kind) {
            this.seq = seq;
            this.userId = userId;
            this.kind = kind;
        }
    }

    /**
     * Every message of every capture hook, in order.
     *
     * <p>A handler can answer after the endpoint returned, for example when the relay
     * approves a key or when a user types a link code in Foundry. The test reads those
     * answers here.
     */
    public static final class Log {
        private static final int MAX = 5000;
        private static final List<Event> EVENTS = new ArrayList<>();
        private static long next = 1;

        private Log() {}

        static synchronized Event add(String userId, String kind) {
            Event event = new Event(next++, userId, kind);
            EVENTS.add(event);
            if (EVENTS.size() > MAX) EVENTS.remove(0);
            return event;
        }

        /** The events with a sequence number above {@code after}. */
        public static synchronized List<Event> after(long after) {
            return EVENTS.stream().filter(e -> e.seq > after).toList();
        }

        /** The sequence number of the last event, or 0. */
        public static synchronized long last() {
            return next - 1;
        }
    }
}
