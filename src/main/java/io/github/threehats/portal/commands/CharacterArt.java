package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.capability.CapabilityException;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.format.RelayText;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.AttachmentInput;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.BotModalInteraction;
import io.github.threehats.portal.interaction.SyntheticInteraction;
import io.github.threehats.portal.menu.LocalAction;
import io.github.threehats.portal.menu.LocalModals;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.menu.feed.RelayQuery;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.service.ActorLookupService;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.components.attachmentupload.AttachmentUpload;
import net.dv8tion.jda.api.components.label.Label;
import net.dv8tion.jda.api.components.textinput.TextInputStyle;
import net.dv8tion.jda.api.modals.Modal;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Set portrait or token, the control of {@code /sheet} that gives the active character a new
 * portrait, a new token image, or both.
 *
 * <p>The image comes from a URL or from an attached file, which the bot uploads as the
 * Foundry user of the reader. One {@code PUT /update} then writes {@code img},
 * {@code prototypeToken.texture.src}, or both. A player must own the character. The bot
 * reads it before the upload and the write, as {@link QuickEdits} does.
 *
 * <p>{@link SheetHub} declares the control and routes its form here, because the form id
 * starts with {@code sheet:}.
 */
@ApplicationScoped
public class CharacterArt {

    /** The control id, and the id of its form. */
    public static final String ID = "sheet:art";

    static final String TARGET_FIELD = "target";
    static final String URL_FIELD = "url";
    static final String FILE_FIELD = "file";

    static final LocalAction ACTION = new LocalAction(ID, MenuHub.SHEET, "Character", "Set portrait or token",
        AccessLevel.PLAYER, "Gives your character a new portrait, token image, or both.", null, "entity:write",
        List.of("entity:read"));

    /** Which images of the character the new image replaces. */
    enum Target {
        PORTRAIT("portrait", "Portrait", "portrait"),
        TOKEN("token", "Token", "token image"),
        BOTH("both", "Portrait and token", "portrait and token image");

        final String key;
        final String label;
        final String noun;

        Target(String key, String label, String noun) {
            this.key = key;
            this.label = label;
            this.noun = noun;
        }

        /** The {@code data} object of the update. */
        Map<String, Object> data(String src) {
            Map<String, Object> out = new LinkedHashMap<>();
            if (this != TOKEN) out.put("img", src);
            if (this != PORTRAIT) out.put("prototypeToken", Map.of("texture", Map.of("src", src)));
            return out;
        }

        static Optional<Target> byKey(String key) {
            return Arrays.stream(values()).filter(t -> t.key.equals(key)).findFirst();
        }
    }

    /**
     * The character that the reader acts as, or null when the reader has none. A failed read
     * of the world throws {@link RelayException}.
     */
    @FunctionalInterface
    interface ActiveActor {
        String uuid(GuildConfig guild, BotInteraction event);
    }

    @Inject GuildContextService guildCtx;
    @Inject LinkLookup links;
    @Inject ActorLookupService actorLookup;
    @Inject FoundryRelayClient relay;
    @Inject AttachmentInput attachments;

    /** Opens the form of the target and the image. */
    void openForm(BotInteraction event) {
        List<Modals.Choice> targets = Arrays.stream(Target.values())
            .map(t -> Modals.Choice.of(t.key, t.label)).toList();
        Modal modal = Modal.create(LocalModals.id(ID, event), "Set portrait or token")
            .addComponents(
                Modals.select(TARGET_FIELD, "Apply to", targets, true),
                Modals.field(URL_FIELD, "Image URL (or attach a file below)", TextInputStyle.SHORT,
                    false, QuickEdits.MAX_URL),
                Label.of("Image file", AttachmentUpload.create(FILE_FIELD)
                    .setRequiredRange(1, 1).setRequired(false).build()))
            .build();
        LocalModals.askOrButton(event, "Set portrait or token", modal, ID);
    }

    /** Reads the form and writes the new art of the active character. */
    void handleModal(BotModalInteraction event, ActiveActor active) {
        BotInteraction as = SyntheticInteraction.from(event).ephemeral().build();
        Optional<GuildConfig> guildOpt = guildCtx.resolve(as);
        LocalModals.acknowledge(event);
        if (guildOpt.isEmpty()) return;
        GuildConfig guild = guildOpt.get();
        Optional<String> user = links.require(guild, as);
        if (user.isEmpty()) return;
        Optional<Target> target = Target.byKey(event.getValue(TARGET_FIELD));
        if (target.isEmpty()) {
            as.getHook().sendEphemeral(EmbedFactory.error("Set portrait or token",
                "Choose portrait, token, or both in the form."));
            return;
        }
        String uuid;
        try {
            uuid = active.uuid(guild, as);
        } catch (RelayException e) {
            as.getHook().sendEphemeral(EmbedFactory.error("Foundry is not reachable", Texts.FOUNDRY_UNREACHABLE));
            return;
        }
        if (uuid == null) {
            as.getHook().sendEphemeral(actorLookup.noCharacter(guild, GuildContextService.discordUserId(as)));
            return;
        }
        if (QuickEdits.DocType.ofUuid(uuid).filter(QuickEdits.DocType.ACTOR::equals).isEmpty()) {
            as.getHook().sendEphemeral(EmbedFactory.error("Set portrait or token",
                "Your active character is not an actor."));
            return;
        }
        QuickEdits.Caller caller = new QuickEdits.Caller(user.get(), guildCtx.isFoundryGm(as));
        String url = event.getValue(URL_FIELD);
        List<AttachmentInput.Attachment> files = event.getAttachments(FILE_FIELD);
        try {
            JsonNode answer = apply(uuid, caller,
                id -> relay.get(guild, "/get", RelayQuery.forUser(caller.foundryUserId(), "uuid", id)),
                () -> target.get().data(QuickEdits.imageSource(url, files,
                    file -> attachments.uploadToWorldFolder(guild, file, caller.foundryUserId()))),
                (id, data) -> relay.put(guild, "/update", Map.of("data", data),
                    RelayQuery.forUser(caller.foundryUserId(), "uuid", id)));
            as.getHook().sendEphemeral(EmbedFactory.success("Set portrait or token", done(target.get(), answer)));
        } catch (CapabilityException e) {
            as.getHook().sendEphemeral(EmbedFactory.error("Set portrait or token", e.getMessage()));
        } catch (RuntimeException e) {
            as.getHook().sendEphemeral(EmbedFactory.error("Set portrait or token",
                RelayText.reasonOr(e, "The world did not accept the change.")));
        }
    }

    /**
     * Checks the caller, builds the {@code data} object and writes it.
     *
     * <p>A player must own the character. The bot refuses before any upload and any write.
     */
    static JsonNode apply(String uuid, QuickEdits.Caller caller, QuickEdits.Read read,
                          Supplier<Map<String, Object>> data, QuickEdits.Write write) {
        if (!caller.gm()) {
            QuickEdits.requireOwner(uuid, caller.foundryUserId(), read);
        }
        return write.update(uuid, data.get());
    }

    static String done(Target target, JsonNode answer) {
        String name = QuickEdits.documentName(answer);
        String which = name.isBlank() ? "Your character" : "**" + name.replace("*", "") + "**";
        return which + " has the new " + target.noun + ".";
    }
}
