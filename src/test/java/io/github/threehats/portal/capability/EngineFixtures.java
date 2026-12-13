package io.github.threehats.portal.capability;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The overlay of the bot, plus entries for four routes that a panel control owns.
 *
 * <p>The overlay excludes these routes, because a control calls each one through its own
 * client. Their shapes still prove the engine: a fixed JSON array, escaped text, a path
 * template with a number, and a PATCH. A test of the engine reads
 * them here. A test of the menus reads the overlay alone.
 */
public final class EngineFixtures {

    private static final String ENTRIES = """
        {
          "post_chat": {
            "hub": "chat", "group": "Messages", "label": "Send a message", "access": "player", "render": "status",
            "params": {
              "content": { "from": "text", "label": "Message", "escapeHtml": true },
              "chatType": { "from": "choice", "label": "Message type", "choices": "core.answerWindows", "optional": true },
              "flavor": { "from": "text", "label": "Flavor text", "optional": true, "escapeHtml": true }
            }
          },
          "get_dnd5e_get_actor_details": {
            "hub": "sheet", "group": "Overview", "label": "Read the whole sheet", "access": "player",
            "system": "dnd5e",
            "render": "entity",
            "params": {
              "actorUuid": { "from": "activeActor" },
              "details": { "from": "const", "value": "[\\"stats\\",\\"abilities\\",\\"skills\\",\\"details\\",\\"conditions\\",\\"resources\\",\\"items\\",\\"spells\\",\\"features\\"]" }
            }
          },
          "post_actors_actorId_hp": {
            "hub": "encounter", "group": "Damage and healing", "label": "Change hit points", "access": "gm",
            "render": "status",
            "params": {
              "actorId": { "from": "pick", "label": "Actor", "source": "world.actors" },
              "delta": { "from": "number", "label": "HP change" },
              "temp": { "from": "bool", "label": "Temporary hit points", "optional": true },
              "clampToMax": { "from": "const", "value": "true" }
            }
          },
          "patch_encounters_encounterId_combatants_combatantId_initiative": {
            "hub": "encounter", "group": "Combatants", "label": "Set the initiative of a combatant",
            "access": "gm", "render": "status",
            "params": {
              "encounterId": { "from": "text", "label": "Encounter" },
              "combatantId": { "from": "text", "label": "Combatant" },
              "initiative": { "from": "number", "label": "Initiative" }
            }
          }
        }
        """;

    private EngineFixtures() {
    }

    /** A registry of the overlay and the four fixture entries. */
    public static CapabilityRegistry registry() {
        OverlayDocument overlay = OverlayLoader.fromClasspath();
        OverlayDocument fixtures = OverlayLoader.parse(ENTRIES, null);
        Map<String, CapabilityOverlay> entries = new LinkedHashMap<>(overlay.entries());
        entries.putAll(fixtures.entries());
        Map<String, String> exclusions = new LinkedHashMap<>(overlay.exclusions());
        exclusions.keySet().removeAll(fixtures.entries().keySet());
        return CapabilityRegistry.of(new OverlayDocument(entries, exclusions));
    }
}
