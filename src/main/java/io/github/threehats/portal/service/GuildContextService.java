package io.github.threehats.portal.service;

import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.capability.CallerLink;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.LinkMethod;
import io.github.threehats.portal.persistence.UserMapping;
import io.github.threehats.portal.persistence.UserMappingRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import io.github.threehats.portal.interaction.BotInteraction;

import java.util.Optional;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.MessageEmbed;

/**
 * The guild row and the two authority tests.
 *
 * <p>{@link #isServerAdmin} is the Discord Manage Server permission, or the server owner. It
 * gives only the pairing and the bot settings, which make no capability call.
 * {@link #isFoundryGm} is a code link or the pairing link to a Foundry user with role 3 or 4.
 * It gives the GM controls. The two tests are separate, because a Discord admin is not always
 * a Foundry GM.
 */
@ApplicationScoped
public class GuildContextService {

    @Inject
    GuildConfigRepository guildConfigRepo;

    @Inject
    UserMappingRepository userMappings;

    @Inject
    FoundryRoleCache roles;

    /**
     * Resolves the guild config for the event's guild. If the server has no config, the
     * method answers privately and returns empty. It works before and after a defer.
     */
    public Optional<GuildConfig> resolve(BotInteraction event) {
        if (event.getGuild() == null) {
            event.replyPrivately(EmbedFactory.error("Server only", Texts.SERVER_ONLY));
            return Optional.empty();
        }
        Optional<GuildConfig> config = guildConfigRepo.findByGuildId(event.getGuild().getId());
        if (config.isEmpty()) {
            event.replyPrivately(EmbedFactory.error("No relay", Texts.NO_RELAY));
        }
        return config;
    }

    /** True when the member holds the Discord Manage Server permission or owns the server. */
    public boolean isServerAdmin(BotInteraction event) {
        if (event.getMember() == null) return false;
        return event.getMember().hasPermission(Permission.MANAGE_SERVER)
            || event.getMember().isOwner();
    }

    public boolean requireServerAdmin(BotInteraction event) {
        if (!isServerAdmin(event)) {
            event.replyPrivately(EmbedFactory.error("Not a server admin",
                "This needs the Manage Server permission in this Discord server."));
            return false;
        }
        return true;
    }

    /** True when the user has a code or pairing link to a Foundry user with role 3 or 4 in this world. */
    public boolean isFoundryGm(BotInteraction event) {
        if (event.getGuild() == null) return false;
        Optional<GuildConfig> guild = guildConfigRepo.findByGuildId(event.getGuild().getId());
        return guild.isPresent()
            && callerLink(guild.get(), discordUserId(event), true)
                .filter(link -> link.valid() && link.access() == AccessLevel.GM).isPresent();
    }

    public boolean requireFoundryGm(BotInteraction event) {
        return requireFoundryGm(event, null);
    }

    /**
     * True when the user is a GM in Foundry. Otherwise the method answers privately and returns
     * false. It works before and after a defer.
     *
     * @param control the label of the control that the refusal names, or null for a whole command
     */
    public boolean requireFoundryGm(BotInteraction event, String control) {
        if (isFoundryGm(event)) {
            return true;
        }
        event.replyPrivately(foundryRoleUnknown(event)
            ? EmbedFactory.error("Role not known", Texts.roleUnknown(control))
            : EmbedFactory.error("Not a GM", Texts.notGm(control)));
        return false;
    }

    /**
     * True when the user has a code or pairing link in this world whose Foundry role the bot
     * cannot read now. Such a user can be a GM, thus the text of {@link Texts#notGm} can be
     * false for this user.
     */
    public boolean foundryRoleUnknown(BotInteraction event) {
        if (event.getGuild() == null) return false;
        Optional<GuildConfig> guild = guildConfigRepo.findByGuildId(event.getGuild().getId());
        return guild.isPresent()
            && callerLink(guild.get(), discordUserId(event), true)
                .filter(link -> link.valid() && !link.roleKnown()).isPresent();
    }

    /**
     * The verified link of the user in the current world, with the current Foundry role.
     *
     * <p>A user with no link costs one database read and no relay call. A link to a Foundry
     * user that the world does not have any more gives empty. A GM link whose user now has
     * role 3 or 4 comes back with {@code valid() == false}, so the caller can say why. A link
     * comes back with {@code roleKnown() == false} when the bot cannot read the current role in
     * time and has no last known role that counts. Such a GM link is not valid. Such a code
     * link is valid at the player level. See {@link FoundryRoleCache}.
     *
     * @param wait true to wait a short time for a new role read when the copy is old. An
     *             autocomplete answer and a menu draw pass false
     */
    public Optional<CallerLink> callerLink(GuildConfig guild, String discordUserId, boolean wait) {
        if (guild == null || discordUserId == null || guild.clientId == null || guild.clientId.isBlank()) {
            return Optional.empty();
        }
        Optional<UserMapping> found = userMappings.findVerified(guild.guildId, guild.clientId, discordUserId);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        UserMapping link = found.get();
        FoundryRoleCache.Lookup role = wait ? roles.role(guild, link) : roles.cachedRole(guild, link);
        if (!role.known()) {
            return Optional.of(CallerLink.roleUnknown(link.foundryUserId, link.method != LinkMethod.GM));
        }
        if (role.role() == null) {
            return Optional.empty();
        }
        return Optional.of(link.method == LinkMethod.GM
            ? CallerLink.byGm(link.foundryUserId, role.role())
            : CallerLink.code(link.foundryUserId, role.role()));
    }

    /**
     * Removes the link of a member in the world of the guild, and forgets the role of its
     * Foundry user.
     *
     * @return false when the member had no link
     */
    public boolean unlink(GuildConfig guild, String discordUserId) {
        Optional<UserMapping> link = userMappings.findVerified(guild.guildId, guild.clientId, discordUserId);
        boolean removed = userMappings.unlink(guild.guildId, guild.clientId, discordUserId);
        link.ifPresent(found -> roles.dropUser(guild, found.foundryUserId));
        return removed;
    }

    /**
     * True when the user has a valid verified link in the current world. Otherwise the method
     * answers privately with {@link #firstMissingStep} and returns false. It works before and
     * after a defer.
     */
    public boolean requireLink(BotInteraction event) {
        Optional<String> refusal = firstMissingStep(event);
        refusal.ifPresent(text -> event.replyPrivately(stepCard(text)));
        return refusal.isEmpty();
    }

    /** The red card for a text of {@link #firstMissingStep}, with the title that the other cards use. */
    private static MessageEmbed stepCard(String step) {
        if (Texts.NO_RELAY.equals(step)) {
            return EmbedFactory.error("No relay", step);
        }
        if (Texts.NO_WORLD.equals(step)) {
            return EmbedFactory.error("No world", step);
        }
        return EmbedFactory.error("No link", step);
    }

    /**
     * The first step that the user must do before the commands work, or empty when the user has
     * a valid verified link in the current world. The order is the relay ({@link Texts#NO_RELAY}),
     * then the world ({@link Texts#NO_WORLD}), then the link ({@link #linkRefusal}). A user with
     * no link costs no relay call.
     */
    public Optional<String> firstMissingStep(BotInteraction event) {
        GuildConfig guild = event.getGuild() == null ? null
            : guildConfigRepo.findByGuildId(event.getGuild().getId()).orElse(null);
        if (guild == null) {
            return Optional.of(Texts.NO_RELAY);
        }
        if (guild.clientId == null || guild.clientId.isBlank()) {
            return Optional.of(Texts.NO_WORLD);
        }
        Optional<CallerLink> link = callerLink(guild, discordUserId(event), true);
        if (link.isPresent() && link.get().valid()) {
            return Optional.empty();
        }
        return Optional.of(linkRefusal(guild, discordUserId(event), link.orElse(null)));
    }

    /**
     * True when the member has a stored link in the current world to a Foundry user that the
     * world does not have any more. {@link #callerLink} gives empty for such a link.
     *
     * @param wait true to wait a short time for a new role read when the copy is old
     */
    public boolean linkedUserGone(GuildConfig guild, String discordUserId, boolean wait) {
        if (guild == null || discordUserId == null || guild.clientId == null || guild.clientId.isBlank()) {
            return false;
        }
        return userMappings.findVerified(guild.guildId, guild.clientId, discordUserId)
            .map(link -> wait ? roles.role(guild, link) : roles.cachedRole(guild, link))
            .filter(role -> role.known() && role.role() == null)
            .isPresent();
    }

    /**
     * The answer to a user with no valid link, with {@link Texts#USER_GONE} for a stored link
     * to a Foundry user that is gone.
     *
     * @param link the link that {@link #callerLink} gave, or null for no link
     */
    public String linkRefusal(GuildConfig guild, String discordUserId, CallerLink link) {
        return link == null && linkedUserGone(guild, discordUserId, false) ? Texts.USER_GONE : linkRefusal(link);
    }

    /**
     * The answer to a user with no valid link.
     *
     * @param link the link that {@link #callerLink} gave, or null for no link
     */
    public static String linkRefusal(CallerLink link) {
        if (link == null) {
            return Texts.NO_LINK;
        }
        return link.roleKnown() ? Texts.gmLinkEnded(null) : Texts.roleUnknown(null);
    }

    /** The Discord user who started the interaction, or null. */
    public static String discordUserId(BotInteraction event) {
        if (event.getMember() != null) return event.getMember().getId();
        return event.getUser() != null ? event.getUser().getId() : null;
    }
}
