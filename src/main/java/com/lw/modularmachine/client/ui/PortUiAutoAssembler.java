package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.client.ui.template.UiTemplateLoader;
import com.lw.modularmachine.machine.component.PortChannelSpec;
import com.lw.modularmachine.machine.component.PortDefinition;
import com.lw.modularmachine.menu.module.ModuleDescriptor;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.SlotSemantic;
import com.lw.modularmachine.menu.module.UiBindingPredicate;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.menu.port.MachinePortMenu;
import com.lw.modularmachine.menu.port.PortMenuModules;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Client-only composition. The definition order binds slots before presentation rules sort pages. */
public final class PortUiAutoAssembler {

    public static final PortUiAutoAssembler DEFAULT = new PortUiAutoAssembler();
    private static final UiBounds PANEL = new UiBounds(0, 0, 176, 166);
    private final Map<PortDefinition, UiBlueprint> definitions = new HashMap<>();
    private final Map<String, UiBlueprint> templates = new HashMap<>();

    public void register(PortDefinition definition, UiBlueprint blueprint) {
        definitions.put(definition, Objects.requireNonNull(blueprint));
    }

    public void register(String template, UiBlueprint blueprint) {
        templates.put(template, Objects.requireNonNull(blueprint));
    }

    public UiBlueprint blueprint(PortDefinition definition) {
        var base = definitions.getOrDefault(definition, templates.getOrDefault(definition.id(), UiBlueprint.DEFAULT));
        var controls = new java.util.HashSet<String>();
        definition.channels().forEach(channel -> {
            controls.add(channel.id());
            controls.add("io_" + channel.id());
            controls.add("gauge_" + channel.id());
            controls.add("group_" + channel.id());
        });
        return UiTemplateLoader.INSTANCE.blueprint(
                ResourceLocation.fromNamespaceAndPath("mmcece", definition.id()),
                base,
                controls);
    }

    public record Screen(AbsoluteLayer panel, UiRoot root, TabPaneElement tabs, SlotPlan plan) {

        public Map<Integer, MachinePortMenu.Position> positions() {
            var slots = new LinkedHashMap<Integer, MachinePortMenu.Position>();
            for (var placement : root.layout()) {
                if (placement.element() instanceof ItemSlotGridElement grid) {
                    grid.positions(placement, panel.bounds().x(), panel.bounds().y(), slots);
                }
            }
            return slots;
        }
    }

    public Screen assemble(PortDefinition definition, List<ModuleDescriptor> modules, SlotPlan plan, UiBindingSource source) {
        return assemble(definition, modules, plan, source, (index, id, bytes) -> {}, 0, 0, null);
    }

    public Screen assemble(PortDefinition definition, List<ModuleDescriptor> modules, SlotPlan plan, UiBindingSource source, UiRoot.Actions actions, int left, int top, Map<String, SlotPlan.Segment> itemSlots) {
        var blueprint = blueprint(definition);
        var panel = new AbsoluteLayer(PANEL.move(left, top), false);
        var root = new UiRoot(panel, source, actions);
        var segments = itemSlots == null ? bindItems(definition, plan) : Map.copyOf(itemSlots);
        var indexed = new HashMap<String, ModuleDescriptor>();
        for (var module : ModuleDescriptor.validate(modules)) {
            indexed.put(module.instanceId(), module);
        }
        boolean single = definition.hasSingleChannel();
        boolean tabs = !single && (definition.channels().size() > 2 || definition.channels().stream().map(c -> c.spec().kind().resource()).distinct().count() == 1);
        var ordered = definition.channels().stream().sorted(Comparator.comparingInt(c -> blueprint.rule(c.id()).order())).toList();
        String texture = "inventory_ludicrous";
        boolean classicGrid = false;
        if (single) {
            var spec = definition.singleChannel().spec();
            var segment = segments.get(definition.singleChannel().id());
            if (spec.kind().resource() != ResourceType.ITEM) {
                texture = "guibar";
            } else if (segment != null && segment.end() == segment.writableEnd() && segment.end() == spec.tier().capacity()) {
                texture = "inventory_" + spec.tier().name();
                classicGrid = true;
            }
        }
        if (blueprint.background() == null) {
            var atlas = new GuiTextures.Atlas(ResourceLocation.fromNamespaceAndPath("mmcece", "textures/gui/" + texture + ".png"), 256, 256);
            panel.add(new TextureRegionElement(UiLayer.BACKGROUND, PANEL, atlas, 0, 0));
        } else {
            panel.add(blueprint.background().apply(PANEL));
        }
        if (blueprint.background() == null && (!single || blueprint != UiBlueprint.DEFAULT && !segments.isEmpty())) {
            panel.add(new GradientRectElement(UiLayer.BACKGROUND, new UiBounds(6, 6, 164, 74), 0xFFC6C6C6));
        }
        var pane = tabs ? panel.add(new TabPaneElement(new UiBounds(6, 5, 164, 75), 16)) : null;
        int pageIndex = 0;
        int barIndex = 0;
        for (var channel : ordered) {
            String id = channel.id();
            var rule = blueprint.rule(id);
            var parent = tabs ? pane.page(id) : panel;
            var type = channel.spec().kind().resource();
            if (type == ResourceType.ITEM) {
                var segment = segments.get(id);
                if (segment != null) {
                    mountItems(parent, plan, segment, channel, rule, classicGrid, single, tabs);
                }
            } else {
                var gauge = indexed.get("gauge_" + id);
                if (gauge == null && single) {
                    gauge = PortMenuModules.GAUGE.descriptor("gauge_" + id, 0);
                }
                if (gauge != null) {
                    var area = rule.bounds();
                    if (area == null) {
                        if (single) {
                            area = new UiBounds(15, 10, 20, 61);
                        } else if (tabs) {
                            area = new UiBounds(72, 2, 20, 54);
                        } else {
                            area = new UiBounds(segments.isEmpty() ? 44 + barIndex * 64 : 146, 10, 20, 61);
                        }
                    }
                    var direction = area.width() > area.height() ? BoundProgressBarElement.Direction.LEFT_TO_RIGHT : BoundProgressBarElement.Direction.BOTTOM_TO_TOP;
                    int color = type == ResourceType.FLUID ? 0xFF3286BC : type == ResourceType.ENERGY ? 0xFFCF4B36 : 0xFF72A748;
                    parent.add(new ResourceGaugeElement(area, gauge, direction, color, type != ResourceType.ENERGY && indexed.containsKey(gauge.instanceId())).visibleWhen(rule.visible()));
                }
                barIndex++;
            }
            if (!single && indexed.containsKey("io_" + id)) {
                int page = pageIndex;
                int y = tabs ? 4 : 4 + page * 74;
                var side = panel.add(new SidePanelElement(PANEL, SidePanelElement.Edge.RIGHT, y, 44, 72));
                side.visibleWhen(bindings -> rule.visible().test(bindings) && (pane == null || pane.active() == page));
                mountSettings(side, id, indexed);
            }
            pageIndex++;
        }
        blueprint.decorate().accept(panel);
        return new Screen(panel, root, pane, plan);
    }

    private static Map<String, SlotPlan.Segment> bindItems(PortDefinition definition, SlotPlan plan) {
        var slots = plan.segments().stream().filter(s -> s.semantic() == SlotSemantic.INPUT || s.semantic() == SlotSemantic.OUTPUT).iterator();
        var result = new LinkedHashMap<String, SlotPlan.Segment>();
        for (var channel : definition.channels()) {
            var kind = channel.spec().kind();
            if (kind.resource() == ResourceType.ITEM) {
                var segment = slots.next();
                if (kind.isInput() != (segment.semantic() == SlotSemantic.INPUT)) {
                    throw new IllegalArgumentException("Mismatched item segment");
                }
                result.put(channel.id(), segment);
            }
        }
        return result;
    }

    private static void mountItems(AbsoluteLayer parent, SlotPlan plan, SlotPlan.Segment segment, PortChannelSpec channel, UiBlueprint.Rule rule, boolean classic, boolean single, boolean tabs) {
        int size = segment.end() - segment.start();
        var area = rule.bounds();
        if (area == null && classic) {
            var tier = channel.spec().tier().name();
            int[] first = MachinePortMenu.itemPosition(tier, 0);
            int columns = switch (tier) {
                case "tiny" -> 1;
                case "small" -> 2;
                case "normal", "reinforced" -> 3;
                case "big", "huge" -> 4;
                default -> 8;
            };
            area = new UiBounds(first[0] - 1, first[1] - 1, columns * 18, Math.ceilDiv(size, columns) * 18);
        }
        if (area == null) {
            area = tabs ? new UiBounds(7, 2, 149, 54) : single ? new UiBounds(16, 7, 149, 72) : new UiBounds(8, 7, 131, 72);
        }
        int columns = Math.max(1, area.width() / 18);
        int height = Math.ceilDiv(size, columns) * 18;
        if (single && !classic) {
            // The original server menu accepts clicks in its current 8 x 4 window only.
            columns = MachinePortMenu.GRID_COLUMNS;
            if (area.width() < columns * 18 || area.height() < MachinePortMenu.VISIBLE_ROWS * 18) {
                throw new IllegalArgumentException("A scrolling single bus requires its classic 8 x 4 viewport");
            }
            var viewport = parent.add(new AbsoluteLayer(new UiBounds(area.x(), area.y(), columns * 18, MachinePortMenu.VISIBLE_ROWS * 18), true));
            viewport.visibleWhen(rule.visible());
            viewport.add(new ItemSlotGridElement(new UiBounds(0, 0, columns * 18, Math.ceilDiv(size, columns) * 18), plan, segment, columns, true, true));
            return;
        }
        if (height > area.height()) {
            columns = Math.max(1, (area.width() - 5) / 18);
            height = Math.ceilDiv(size, columns) * 18;
            var viewport = parent.add(new ScrollViewElement(area, height, 18));
            viewport.visibleWhen(rule.visible());
            parent = viewport.content();
            area = new UiBounds(0, 0, columns * 18, height);
        }
        parent.add(new ItemSlotGridElement(area, plan, segment, columns, !single || rule.bounds() != null || !classic).visibleWhen(rule.visible()));
    }

    private static void mountSettings(SidePanelElement panel, String id, Map<String, ModuleDescriptor> modules) {
        var io = modules.get("io_" + id);
        var group = modules.get("group_" + id);
        panel.add(new GradientRectElement(UiLayer.BEHIND_SLOTS, new UiBounds(0, 0, 44, 72), 0xFFC6C6C6));
        panel.add(new CustomDrawElement(UiLayer.FOREGROUND, new UiBounds(2, 2, 40, 10), c -> {
            c.graphics().drawString(c.font(), c.font().plainSubstrByWidth(id, 40), 0, 0, 0xFF404040, false);
            if (c.hovered()) {
                c.tooltip(List.of(Component.literal(id)));
            }
        }));
        if (io != null) {
            var faces = panel.add(new GridLayout(2, 13, 2, 19, 13, 1));
            for (var face : Direction.values()) {
                String prefix = io.instanceId() + ".";
                int bit = 1 << face.get3DDataValue();
                faces.add(new CustomDrawElement(UiLayer.FOREGROUND, new UiBounds(0, 0, 19, 13), c -> {
                    boolean enabled = (c.bindings().integer(prefix + "mask") & bit) != 0;
                    c.graphics().fill(0, 0, 19, 13, enabled ? 0xFF347968 : 0xFF707070);
                    c.graphics().drawCenteredString(c.font(), face.getName().substring(0, 1).toUpperCase(Locale.ROOT), 9, 2, 0xFFFFFFFF);
                    if (c.hovered()) {
                        c.tooltip(List.of(Component.literal(id + " / " + face.getName())));
                    }
                }, (event, source, actions) -> {
                    if (event.kind() != UiEvent.Kind.PRESS || event.code() != 0 || !UiBindingPredicate.flag(prefix + "editable").test(source)) {
                        return false;
                    }
                    boolean enabled = (source.integer(prefix + "mask") & bit) == 0;
                    actions.send(io.moduleIndex(), PortMenuModules.SET_FACE, PortMenuModules.AUTO_IO.encodeAction(PortMenuModules.SET_FACE, new PortMenuModules.SetFace(face, enabled)));
                    return true;
                }));
            }
        }
        if (group != null) {
            panel.add(new CustomDrawElement(UiLayer.FOREGROUND, new UiBounds(2, 56, 39, 14), c -> {
                c.graphics().fill(0, 0, 39, 14, 0xFF606B76);
                String value = c.bindings().get(group.instanceId() + ".value").text();
                c.graphics().drawCenteredString(c.font(), c.font().plainSubstrByWidth("#" + value, 38), 19, 3, 0xFFFFFFFF);
                if (c.hovered()) {
                    c.tooltip(List.of(Component.translatable("menu.mmcece.group.title"), Component.literal(value)));
                }
            }, (event, source, actions) -> {
                if (event.kind() != UiEvent.Kind.PRESS || event.code() != 0) {
                    return false;
                }
                actions.send(group.moduleIndex(), PortMenuModules.ACTIVATE, new byte[0]);
                return true;
            }));
        }
    }
}
