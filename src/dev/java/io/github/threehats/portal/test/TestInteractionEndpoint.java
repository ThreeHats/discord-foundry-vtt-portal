package io.github.threehats.portal.test;

import io.github.threehats.portal.bot.SlashCommandRouter;
import io.github.threehats.portal.commands.HubNavigation;
import io.github.threehats.portal.config.BotConfig;
import io.github.threehats.portal.interaction.TestBotButtonInteraction;
import io.github.threehats.portal.interaction.TestBotInteraction;
import io.github.threehats.portal.interaction.TestBotModalInteraction;
import io.github.threehats.portal.interaction.TestBotSelectInteraction;
import io.github.threehats.portal.service.ScopeRefresher;
import io.quarkus.arc.profile.IfBuildProfile;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import io.github.threehats.portal.interaction.CaptureHook;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.List;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.modals.Modal;

@Path("/test/interact")
@ApplicationScoped
@IfBuildProfile(anyOf = {"test", "dev"})
public class TestInteractionEndpoint {

    @Inject SlashCommandRouter router;
    @Inject TestEndpointSetup setup;
    @Inject BotConfig config;
    @Inject ScopeRefresher scopes;

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public TestInteractionResponse interact(TestInteractionRequest req) {
        LAST_MODAL.remove();
        TestInteractionResponse resp = route(req);
        resp.modal = LAST_MODAL.get();
        LAST_MODAL.remove();
        return resp;
    }

    private TestInteractionResponse route(TestInteractionRequest req) {
        if (!config.testMode()) {
            throw new NotFoundException();
        }
        if (req.getRelayUrl() != null) {
            setup.ensureGuildConfig(req.getGuildId(), req.getRelayUrl(), req.getApiKey(), req.getClientId());
            scopes.refreshIfUnknown(req.getGuildId());
        }
        if (req.getFoundryUserId() != null) {
            setup.ensureUserMapping(req.getGuildId(), req.getClientId(), req.getUserId(), req.getFoundryUserId());
        }

        if (req.getAutocomplete() != null) {
            return TestInteractionResponse.choices(router.autocomplete(req.getCommand(),
                req.autocompleteOption != null ? req.autocompleteOption : HubNavigation.ACTION_OPTION, req.getAutocomplete(), req.getGuildId(), req.getUserId(),
                req.isGm()));
        }

        if (req.getModalId() != null) {
            TestBotModalInteraction modal = new TestBotModalInteraction(
                req.getModalId(), req.getModalValues(), req.getModalMultiValues(),
                req.getUserId(), req.getGuildId(), req.isGm()).withAttachments(req.getModalAttachments());
            router.routeModal(modal);
            List<MessageEmbed> embeds =
                modal.getCapturedEditedEmbeds().isEmpty() ? modal.getCapturedEmbeds() : modal.getCapturedEditedEmbeds();
            return TestInteractionResponse.of(embeds, modal.getCapturedMessages(),
                List.of(), modal.getCapturedComponents(), modal.getCapturedV2Components(), null);
        }

        if (req.getComponentId() != null && req.getSelectValues() != null) {
            TestBotSelectInteraction select = new TestBotSelectInteraction(
                req.getComponentId(), req.getSelectValues(), req.getUserId(), req.getGuildId(), req.isGm());
            router.routeSelect(select);
            List<MessageEmbed> embeds =
                select.getCapturedEditedEmbeds().isEmpty() ? select.getCapturedEmbeds() : select.getCapturedEditedEmbeds();
            return TestInteractionResponse.of(embeds, select.getCapturedMessages(),
                List.of(), select.getCapturedComponents(), select.getCapturedV2Components(),
                modalId(select.getCapturedModal()));
        }

        if (req.getComponentId() != null) {
            TestBotButtonInteraction btn = new TestBotButtonInteraction(
                req.getComponentId(), req.getUserId(), req.getGuildId(), req.isGm());
            router.routeButton(btn);
            List<MessageEmbed> embeds =
                btn.getCapturedEditedEmbeds().isEmpty() ? btn.getCapturedEmbeds() : btn.getCapturedEditedEmbeds();
            return TestInteractionResponse.of(embeds, btn.getCapturedMessages(),
                List.of(), btn.getCapturedComponents(), btn.getCapturedV2Components(),
                modalId(btn.getCapturedModal()));
        }

        TestBotInteraction interaction = new TestBotInteraction(
            req.getCommand(), req.getUserId(), req.getGuildId(), req.isGm(), req.getOptions());
        router.route(interaction);
        // A command can answer with a modal. /do opens the form of a capability that way.
        // A command that deferred a reply writes its answer as an edit, as the component
        // handlers do, so the same fallback applies here.
        List<MessageEmbed> commandEmbeds = interaction.getCapturedEmbeds().isEmpty()
            ? interaction.getCapturedEditedEmbeds() : interaction.getCapturedEmbeds();
        TestInteractionResponse resp = TestInteractionResponse.of(commandEmbeds, interaction.getCapturedMessages(),
            interaction.getCapturedFileNames(), interaction.getCapturedComponents(),
            interaction.getCapturedV2Components(), modalId(interaction.getCapturedModal()));
        resp.deferredEphemeral = interaction.getDeferredEphemeral();
        return resp;
    }

    /** The messages that the capture hooks recorded after {@code after}, late answers included. */
    @GET
    @Path("/log")
    @Produces(MediaType.APPLICATION_JSON)
    public List<TestLogEvent> log(@QueryParam("after") @DefaultValue("0") long after) {
        if (!config.testMode()) {
            throw new NotFoundException();
        }
        return CaptureHook.Log.after(after).stream().map(TestLogEvent::from).toList();
    }

    private String modalId(Modal modal) {
        if (modal != null) {
            LAST_MODAL.set(modal.toData().toString());
        }
        return modal == null ? null : modal.getId();
    }

    /** The JSON of the last modal that a request opened, for the response of that request. */
    static final ThreadLocal<String> LAST_MODAL = new ThreadLocal<>();
}
