package io.github.threehats.portal.menu;

import io.github.threehats.portal.capability.FieldKind;
import io.github.threehats.portal.interaction.AttachmentInput;
import io.github.threehats.portal.interaction.TestBotModalInteraction;
import net.dv8tion.jda.api.components.attachmentupload.AttachmentUpload;
import net.dv8tion.jda.api.components.label.Label;
import net.dv8tion.jda.api.modals.Modal;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A file field opens as a Discord file upload, and the state keeps the file as text. */
class AttachmentFieldFormTest {

    private static final ParamField FILE = new ParamField("fileData", FieldKind.ATTACHMENT, "Image or video",
        true, List.of(), null);

    private static final AttachmentInput.Attachment MAP = new AttachmentInput.Attachment(
        "https://cdn.discordapp.com/attachments/1/2/map.png", "map.png", "image/png", 2048);

    @Test
    void theFieldIsAFileUpload() {
        FormPlan plan = new FormPlan("post_upload", "Upload a file", List.of(FILE));
        Modal modal = FormBuilder.build(plan, 0, "form", Map.of());

        Label label = assertInstanceOf(Label.class, modal.getComponents().get(0));
        AttachmentUpload upload = assertInstanceOf(AttachmentUpload.class, label.getChild());
        assertEquals("fileData", upload.getCustomId());
        assertTrue(upload.isRequired());
        assertEquals(1, upload.getMaxValues());
    }

    @Test
    void theAnswerHoldsTheFileAsText() {
        FormPlan plan = new FormPlan("post_upload", "Upload a file", List.of(FILE));
        TestBotModalInteraction event = new TestBotModalInteraction("form", Map.of(), "u1", "g1", true) {
            @Override
            public List<AttachmentInput.Attachment> getAttachments(String fieldId) {
                return "fileData".equals(fieldId) ? List.of(MAP) : List.of();
            }
        };

        Map<String, String> answers = FormBuilder.read(plan, 0, event);

        assertEquals(MAP, AttachmentInput.Attachment.fromJson(answers.get("fileData")));
        assertTrue(FormBuilder.validate(plan, answers).isEmpty());
        assertEquals("map.png", FILE.labelOf(answers.get("fileData")));
    }

    @Test
    void noFileLeavesTheFormOpen() {
        FormPlan plan = new FormPlan("post_upload", "Upload a file", List.of(FILE));
        TestBotModalInteraction event = new TestBotModalInteraction("form", Map.of(), "u1", "g1", true);

        Map<String, String> answers = FormBuilder.read(plan, 0, event);

        assertTrue(answers.isEmpty());
        assertEquals(1, FormBuilder.validate(plan, answers).size());
        assertEquals(1, FormBuilder.requiredStepCount(plan));
    }

    @Test
    void refusesAValueThatIsNotAFileFromTheForm() {
        FormPlan plan = new FormPlan("post_upload", "Upload a file", List.of(FILE));

        assertEquals(List.of("Image or video needs a file from the form."),
            FormBuilder.validate(plan, Map.of("fileData", "{\"path\":\"/etc/passwd\"}")));
        assertEquals(1, FormBuilder.validate(plan, Map.of("fileData", "not json")).size());
    }
}
