package io.github.threehats.portal.test;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import io.github.threehats.portal.interaction.AttachmentInput;
import java.util.List;
import java.util.Map;

@JsonIgnoreProperties(ignoreUnknown = true)
public class TestInteractionRequest {
    public String command;
    public String guildId;
    public String userId;
    public boolean gm;
    public String relayUrl;
    public String apiKey;
    public String clientId;
    public String foundryUserId;
    public Map<String, String> options;
    public String componentId;
    public List<String> selectValues;
    public String modalId;
    public Map<String, String> modalValues;
    /** Every value of a modal multi select, by field name. */
    public Map<String, List<String>> modalMultiValues;
    /** The text typed into the action option. The answer then holds the autocomplete choices. */
    public String autocomplete;
    /** The option that the autocomplete text is for. The default is the action option. */
    public String autocompleteOption;
    /** The files of each modal file field, by field name. */
    public Map<String, List<AttachmentInput.Attachment>> modalAttachments;

    public String getCommand() { return command; }
    public String getGuildId() { return guildId; }
    public String getUserId() { return userId; }
    public boolean isGm() { return gm; }
    public String getRelayUrl() { return relayUrl; }
    public String getApiKey() { return apiKey; }
    public String getClientId() { return clientId; }
    public String getFoundryUserId() { return foundryUserId; }
    public Map<String, String> getOptions() { return options; }
    public String getComponentId() { return componentId; }
    public void setComponentId(String componentId) { this.componentId = componentId; }
    public List<String> getSelectValues() { return selectValues; }
    public String getModalId() { return modalId; }
    public Map<String, String> getModalValues() { return modalValues; }
    public Map<String, List<String>> getModalMultiValues() { return modalMultiValues; }
    public String getAutocomplete() { return autocomplete; }
    public Map<String, List<AttachmentInput.Attachment>> getModalAttachments() { return modalAttachments; }
}
