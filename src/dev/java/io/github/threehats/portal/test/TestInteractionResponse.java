package io.github.threehats.portal.test;

import io.github.threehats.portal.menu.CapabilitySearch;
import net.dv8tion.jda.api.components.MessageTopLevelComponent;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.entities.MessageEmbed;

import io.github.threehats.portal.interaction.CaptureHook;
import java.util.List;
import java.util.stream.Collectors;

public class TestInteractionResponse {
    public List<EmbedData> embeds;
    public List<String> messages;
    public List<String> files;
    public List<ComponentData> components;
    /** The Components V2 tree, nested. The list stays empty while a handler uses embeds. */
    public List<ComponentData> v2Components;
    public String modalId;
    /** The JSON that Discord gets for the modal, with its title and fields. */
    public String modal;
    /** The autocomplete choices, for a request that carries the typed text. */
    public List<CapabilitySearch.Suggestion> choices;
    /** True when the command deferred a private reply, false for a public one, null when it did not defer. */
    public Boolean deferredEphemeral;
    /** The sequence number of the last capture log event when the request ended. */
    public long logSeq = CaptureHook.Log.last();

    public static TestInteractionResponse choices(List<CapabilitySearch.Suggestion> choices) {
        TestInteractionResponse resp = of(List.of(), List.of());
        resp.choices = choices;
        return resp;
    }

    public static TestInteractionResponse of(List<MessageEmbed> embeds, List<String> messages) {
        return of(embeds, messages, List.of(), List.of(), null);
    }

    public static TestInteractionResponse of(List<MessageEmbed> embeds, List<String> messages, List<String> files) {
        return of(embeds, messages, files, List.of(), null);
    }

    public static TestInteractionResponse of(List<MessageEmbed> embeds, List<String> messages,
                                             List<String> files, List<ActionRow> components, String modalId) {
        return of(embeds, messages, files, components, List.of(), modalId);
    }

    public static TestInteractionResponse of(List<MessageEmbed> embeds, List<String> messages,
                                             List<String> files, List<ActionRow> components,
                                             List<? extends MessageTopLevelComponent> v2Components,
                                             String modalId) {
        TestInteractionResponse resp = new TestInteractionResponse();
        resp.embeds = embeds.stream().map(EmbedData::from).collect(Collectors.toList());
        resp.messages = messages;
        resp.files = files;
        resp.components = ComponentData.fromRows(components);
        resp.v2Components = ComponentData.fromV2(v2Components);
        resp.modalId = modalId;
        return resp;
    }
}
