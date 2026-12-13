package io.github.threehats.portal.menu;

import io.github.threehats.portal.capability.FieldKind;
import io.github.threehats.portal.interaction.ComponentView;
import jakarta.enterprise.inject.Vetoed;
import net.dv8tion.jda.api.components.Component;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.components.utils.ComponentIterator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Test doubles and component readers that the menu tests share. */
final class Fakes {

    private Fakes() {}

    /**
     * A catalog that serves a fixed set of capabilities, plans and picker feeds.
     *
     * <p>{@code @Vetoed}, because the scope of {@link RegistryCatalog} is inherited, and a
     * Quarkus test would find two beans of that type.
     */
    @Vetoed
    static final class Catalog extends RegistryCatalog {

        final Map<String, List<CapabilityView>> byGroup = new LinkedHashMap<>();
        final Map<String, FormPlan> plans = new LinkedHashMap<>();
        final Map<String, List<PickerItem>> feeds = new LinkedHashMap<>();
        /** The ids that an overlay marks with {@code "quick": true}, in button order. */
        final List<String> quick = new ArrayList<>();
        int planCalls;

        Catalog add(CapabilityView view, FormPlan plan) {
            byGroup.computeIfAbsent(key(view.hub(), view.group()), k -> new ArrayList<>()).add(view);
            plans.put(view.id(), plan);
            return this;
        }

        /** Marks one capability for a landing screen button. */
        Catalog markQuick(String capabilityId) {
            quick.add(capabilityId);
            return this;
        }

        /** Serves one fixed list under a feed name. */
        Catalog feed(String source, List<PickerItem> items) {
            feeds.put(source, items);
            return this;
        }

        @Override
        public List<CapabilityView> quick(MenuHub hub, MenuContext ctx) {
            List<CapabilityView> out = new ArrayList<>();
            for (String id : quick) {
                find(id, ctx).filter(v -> v.hub() == hub).ifPresent(out::add);
            }
            return out;
        }

        @Override
        public List<String> groups(MenuHub hub, MenuContext ctx) {
            List<String> out = new ArrayList<>();
            byGroup.forEach((key, views) -> {
                if (!key.startsWith(hub.id() + "/")) {
                    return;
                }
                boolean visible = views.stream().anyMatch(v -> v.visibleTo(ctx));
                String group = key.substring(hub.id().length() + 1);
                if (visible && !out.contains(group)) {
                    out.add(group);
                }
            });
            return out;
        }

        @Override
        public List<CapabilityView> all(MenuContext ctx) {
            return byGroup.values().stream().flatMap(List::stream)
                .filter(v -> v.visibleTo(ctx)).toList();
        }

        @Override
        public List<CapabilityView> list(MenuHub hub, String group, MenuContext ctx) {
            return byGroup.getOrDefault(key(hub, group), List.of()).stream()
                .filter(v -> v.visibleTo(ctx)).toList();
        }

        @Override
        public Optional<CapabilityView> find(String capabilityId, MenuContext ctx) {
            return byGroup.values().stream().flatMap(List::stream)
                .filter(v -> v.id().equals(capabilityId))
                .filter(v -> v.visibleTo(ctx))
                .findFirst();
        }

        @Override
        public FormPlan plan(CapabilityView capability, MenuContext ctx, FormLists lists) {
            planCalls++;
            return plans.getOrDefault(capability.id(), FormPlan.empty(capability.id(), capability.label()));
        }

        @Override
        public boolean mayStartWithModal(CapabilityView capability) {
            FormPlan plan = plans.getOrDefault(capability.id(), FormPlan.empty(capability.id(), capability.label()));
            return !capability.access().requiresConfirm() && plan.pickFields().isEmpty()
                && !plan.modalFields().isEmpty();
        }

        @Override
        public String pickerLabel(CapabilityView capability, String name) {
            FormPlan plan = plans.getOrDefault(capability.id(), FormPlan.empty(capability.id(), capability.label()));
            ParamField field = name == null ? null : plan.field(name);
            return field == null || field.kind() != FieldKind.PICK
                ? null : field.label();
        }

        @Override
        public List<PickerItem> items(String source, MenuContext ctx) {
            return feeds.getOrDefault(source, List.of());
        }

        private static String key(MenuHub hub, String group) {
            return hub.id() + "/" + group;
        }
    }

    /** A list of numbered rows, as a busy character sheet gives. */
    static List<PickerItem> items(String prefix, int count) {
        List<PickerItem> out = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) {
            out.add(PickerItem.of(prefix + "-" + i, prefix + " " + i));
        }
        return out;
    }

    /** Every button in a panel, in tree order. */
    static List<Button> buttons(ComponentView view) {
        List<Button> out = new ArrayList<>();
        for (Component c : ComponentIterator.createStream(view.components()).toList()) {
            if (c instanceof Button b) {
                out.add(b);
            }
        }
        return out;
    }

    /** Every select menu in a panel, in tree order. */
    static List<StringSelectMenu> selects(ComponentView view) {
        List<StringSelectMenu> out = new ArrayList<>();
        for (Component c : ComponentIterator.createStream(view.components()).toList()) {
            if (c instanceof StringSelectMenu s) {
                out.add(s);
            }
        }
        return out;
    }

    /** The first select menu whose id names the given action. */
    static StringSelectMenu select(ComponentView view, String action) {
        return selects(view).stream()
            .filter(s -> action.equals(MenuIds.action(s.getCustomId())))
            .findFirst().orElseThrow(() -> new AssertionError("No select for " + action));
    }

    /** The first button whose id names the given action. */
    static Button button(ComponentView view, String action) {
        return buttons(view).stream()
            .filter(b -> action.equals(MenuIds.action(b.getCustomId())))
            .findFirst().orElseThrow(() -> new AssertionError("No button for " + action));
    }

    /** True when the panel holds a control for the given action. */
    static boolean has(ComponentView view, String action) {
        return buttons(view).stream().anyMatch(b -> action.equals(MenuIds.action(b.getCustomId())))
            || selects(view).stream().anyMatch(s -> action.equals(MenuIds.action(s.getCustomId())));
    }
}
