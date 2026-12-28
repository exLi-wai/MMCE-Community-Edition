package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.hatch.HatchFeatures.Module;
import com.lw.modularmachine.client.ui.template.UiTemplateLoader;
import com.lw.modularmachine.machine.component.HatchChannelSpec;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.menu.PlayerInventorySlots.Position;
import com.lw.modularmachine.menu.hatch.MachineHatchMenu;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.SlotSemantic;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/** Bind physical segments in definition order before sorting the presentation. */
public final class HatchUiAutoAssembler {

    public static final HatchUiAutoAssembler DEFAULT = new HatchUiAutoAssembler();
    private static final UiBounds PANEL = new UiBounds(0, 0, 176, 166);
    private static final String INVENTORY = "player.inventory";
    private static final String HOTBAR = "player.hotbar";
    private final Map<ResourceLocation, UiBlueprint> overrides = new HashMap<>();
    private final UiTemplateLoader loader;

    public HatchUiAutoAssembler() {
        this(UiTemplateLoader.INSTANCE);
    }

    public HatchUiAutoAssembler(UiTemplateLoader loader) {
        this.loader = loader;
    }

    public void register(ResourceLocation hatchId, UiBlueprint blueprint) {
        overrides.put(Objects.requireNonNull(hatchId), Objects.requireNonNull(blueprint));
    }

    public record Host(ResourceLocation hatchId, HatchDefinition definition, SlotPlan plan, Map<String, SlotPlan.Segment> items, UiBindingSource bindings, HatchUiActions actions) {

        public Host {
            items = Map.copyOf(items);
        }

        Set<String> controls() {
            var ids = new HashSet<>(List.of(INVENTORY, HOTBAR));
            for (var channel : definition.channels()) {
                ids.add(channel.id());
                if (!definition.hasSingleChannel() && actions.hasFaces(channel.id())) {
                    ids.add(Module.AUTO_IO.instanceId(channel.id()));
                }
            }
            return ids;
        }
    }

    public record Screen(AbsoluteLayer panel, UiRoot root, TabPaneElement tabs, SlotPlan plan, boolean legacy, long generation) {

        public Map<Integer, Position> positions() {
            return root.slotPositions();
        }
    }

    /** Only the last step may publish slot views. A rejected tree and all its callbacks stay local. */
    public Screen assemble(Host host, int width, int height, Consumer<Screen> mount) {
        var templateId = host.definition().uiTemplate();
        var base = templateId == null ? overrides.getOrDefault(host.hatchId(), UiBlueprint.DEFAULT) : overrides.getOrDefault(host.hatchId(), overrides.getOrDefault(templateId, UiBlueprint.DEFAULT));
        var controls = host.controls();
        Function<UiBlueprint, Screen> mountBlueprint = blueprint -> {
            if (!controls.containsAll(blueprint.rules().keySet())) {
                throw new IllegalArgumentException("Unknown port control");
            }
            var screen = build(host, blueprint, width, height);
            mount.accept(screen);
            return screen;
        };
        if (templateId == null) {
            return loader.assemble(host.hatchId(), base, controls, host.actions().buttons(), mountBlueprint);
        }

        return loader.assemble(loader.targets(host.hatchId(), templateId), base, controls, host.actions().buttons(), mountBlueprint);
    }

    private Screen build(Host host, UiBlueprint blueprint, int width, int height) {
        var window = blueprint.sizeOr(PANEL);
        if (window.x() != 0 || window.y() != 0 || window.width() > 4096 || window.height() > 4096) {
            throw new IllegalArgumentException("Invalid port window");
        }
        var panel = new AbsoluteLayer(window.move((width - window.width()) / 2, (height - window.height()) / 2), false);
        var root = new UiRoot(panel, host.bindings(), host.actions().send());
        boolean single = host.definition().hasSingleChannel();
        boolean legacy = single && blueprint == UiBlueprint.DEFAULT;
        var ordered = host.definition().channels().stream().sorted(Comparator.comparingInt(c -> blueprint.rule(c.id()).order())).toList();
        boolean tabs = switch (blueprint.layout()) {
            case AUTO -> !single && (ordered.size() > 2 || ordered.getFirst().spec().kind().resource() == ordered.getLast().spec().kind().resource());
            case TABS -> true;
            case ABSOLUTE -> false;
        };
        boolean classic = classicItems(host);
        mountBackground(panel, window, host, blueprint, classic);
        var occupied = new ArrayList<UiBounds>();
        int inventoryTop = mountPlayer(panel, host.plan(), blueprint, window, occupied);
        var pane = tabs ? panel.add(new TabPaneElement(new UiBounds(6, 5, window.width() - 12, inventoryTop - 8), 16)) : null;
        int bar = 0;
        for (int page = 0; page < ordered.size(); page++) {
            var channel = ordered.get(page);
            String id = channel.id();
            var rule = blueprint.rule(id);
            var parent = tabs ? pane.page(id) : panel;
            var area = rule.place(null, parent.bounds().width(), blueprint.style().padding());
            if (!single && blueprint.layout() == UiBlueprint.Layout.ABSOLUTE && area == null) {
                throw new IllegalArgumentException("Missing absolute bounds for " + id);
            }
            var type = channel.spec().kind().resource();
            if (!channel.spec().hasGauge()) {
                var segment = host.items().get(id);
                if (segment != null) {
                    if (area == null) {
                        area = itemArea(channel, segment, parent.bounds(), single, tabs, classic && !tabs && rule.columns() == 0);
                    }
                    checkArea(parent, area, tabs, occupied);
                    mountItems(parent, host.plan(), segment, area, rule, blueprint, single, legacy && !classic);
                } else if (area != null) {
                    throw new IllegalArgumentException("Unbound channel " + id);
                }
            } else if (!legacy) {
                if (area == null) {
                    area = gaugeArea(parent.bounds(), single, tabs, host.items().isEmpty(), bar);
                }
                bar++;
                checkArea(parent, area, tabs, occupied);
                if (rule.columns() != 0) {
                    throw new IllegalArgumentException("Columns on a gauge");
                }
                var direction = area.width() > area.height() ? BoundProgressBarElement.Direction.LEFT_TO_RIGHT : BoundProgressBarElement.Direction.BOTTOM_TO_TOP;
                int color = type == ResourceType.FLUID ? 0xFF3286BC : type == ResourceType.ENERGY ? 0xFFCF4B36 : 0xFF72A748;
                var name = Module.GAUGE.instanceId(id);
                var action = host.actions().buttons().get(name + ".activate");
                parent.add(new ResourceGaugeElement(area, name, direction, color, action).visibleWhen(rule.visible()));
            }
            if (!single && host.actions().hasFaces(id)) {
                mountSettings(panel, window, pane, page, id, blueprint, host.actions());
            }
        }
        blueprint.decorate().accept(panel);
        var result = new Screen(panel, root, pane, host.plan(), legacy, loader.generation());
        result.positions();
        return result;
    }

    private static boolean classicItems(Host host) {
        if (!host.definition().hasSingleChannel()) {
            return false;
        }
        var channel = host.definition().singleChannel();
        var segment = host.items().get(channel.id());
        return segment != null && segment.end() == segment.writableEnd() && segment.end() == channel.spec().tier().capacity();
    }

    private static void mountBackground(AbsoluteLayer panel, UiBounds window, Host host, UiBlueprint blueprint, boolean classic) {
        if (blueprint == UiBlueprint.DEFAULT) {
            boolean single = host.definition().hasSingleChannel();
            String texture = "inventory_ludicrous";
            if (classic) {
                texture = "inventory_" + host.definition().singleChannel().spec().tier().name();
            } else if (single && host.items().isEmpty()) {
                texture = "guibar";
            }
            var atlas = new GuiTextures.Atlas(ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "textures/gui/" + texture + ".png"), 256, 256);
            panel.add(new TextureRegionElement(UiLayer.BACKGROUND, window, atlas, 0, 0));
            if (!single) {
                panel.add(new GradientRectElement(UiLayer.BACKGROUND, new UiBounds(6, 6, 164, 74), 0xFFC6C6C6));
            }
        } else {
            blueprint.mountBackground(panel, window);
        }
    }

    private static int mountPlayer(AbsoluteLayer panel, SlotPlan plan, UiBlueprint blueprint, UiBounds window, List<UiBounds> occupied) {
        int top = window.height();
        for (var segment : plan.segments()) {
            boolean inventory = segment.semantic() == SlotSemantic.PLAYER_INVENTORY;
            if (!inventory && segment.semantic() != SlotSemantic.PLAYER_HOTBAR) {
                continue;
            }
            var rule = blueprint.rule(inventory ? INVENTORY : HOTBAR);
            var fallback = new UiBounds((window.width() - 162) / 2, window.height() - (inventory ? 83 : 25), 162, inventory ? 54 : 18);
            var area = rule.place(fallback, window.width(), blueprint.style().padding());
            checkArea(panel, area, false, occupied);
            int columns = rule.columns() == 0 ? 9 : rule.columns();
            panel.add(new ItemSlotGridElement(area, plan, segment, columns, blueprint != UiBlueprint.DEFAULT, blueprint.style().slot()).visibleWhen(rule.visible()));
            top = Math.min(top, area.y());
        }
        return top;
    }

    private static void checkArea(AbsoluteLayer parent, UiBounds area, boolean tabs, List<UiBounds> occupied) {
        area.requireInside(parent.bounds().width(), parent.bounds().height());
        if (!tabs) {
            for (var other : occupied) {
                var overlap = other.intersect(area);
                if (overlap.width() > 0 && overlap.height() > 0) {
                    throw new IllegalArgumentException("Overlapping port controls");
                }
            }
            occupied.add(area);
        }
    }

    private static UiBounds itemArea(HatchChannelSpec channel, SlotPlan.Segment segment, UiBounds parent, boolean single, boolean tabs, boolean classic) {
        if (classic) {
            var tier = channel.spec().tier().name();
            int[] first = MachineHatchMenu.itemPosition(tier, 0);
            int columns = switch (tier) {
                case "tiny" -> 1;
                case "small" -> 2;
                case "normal", "reinforced" -> 3;
                case "big", "huge" -> 4;
                default -> 8;
            };
            return new UiBounds(first[0] - 1, first[1] - 1, columns * 18, Math.ceilDiv(segment.end() - segment.start(), columns) * 18);
        }
        if (tabs) {
            return new UiBounds(7, 2, parent.width() - 15, parent.height() - 5);
        }
        return single ? new UiBounds(16, 7, 154, 72) : new UiBounds(8, 7, parent.width() - 45, 72);
    }

    private static UiBounds gaugeArea(UiBounds parent, boolean single, boolean tabs, boolean onlyBars, int index) {
        if (tabs) {
            return new UiBounds((parent.width() - 20) / 2, 2, 20, parent.height() - 5);
        }
        int x = single ? 15 : onlyBars ? (parent.width() - 88) / 2 + index * 64 : parent.width() - 30;
        return new UiBounds(x, 10, 20, 61);
    }

    private static void mountItems(AbsoluteLayer parent, SlotPlan plan, SlotPlan.Segment segment, UiBounds area, UiBlueprint.Rule rule, UiBlueprint blueprint, boolean single, boolean legacyScroll) {
        int size = segment.end() - segment.start();
        int columns = rule.columns() == 0 ? area.width() / 18 : rule.columns();
        if (columns < 1 || columns > area.width() / 18 || area.height() < 18) {
            throw new IllegalArgumentException("Item grid does not fit");
        }
        int rows = area.height() / 18;
        if (rule.columns() == 0 && !legacyScroll && size > rows * columns) {
            columns = Math.max(1, (area.width() - ScrollViewElement.TRACK) / 18);
        }
        if (single && size > MachineHatchMenu.VISIBLE_SLOTS) {
            rows = Math.min(rows, MachineHatchMenu.maximumViewRows(columns));
            if (rows == 0) {
                throw new IllegalArgumentException("Row exceeds v1 slot window");
            }
        }
        int height = Math.ceilDiv(size, columns) * 18;
        if (height > rows * 18) {
            var view = new UiBounds(area.x(), area.y(), area.width(), rows * 18);
            boolean track = !legacyScroll && columns * 18 + ScrollViewElement.TRACK <= area.width();
            var background = blueprint.style().scrollBackground();
            if (background != null) {
                parent.add(new NineSliceElement(UiLayer.BEHIND_SLOTS, view, background).visibleWhen(rule.visible()));
            }
            var viewport = parent.add(new ScrollViewElement(view, height, 18, track));
            viewport.visibleWhen(rule.visible());
            parent = viewport.content();
            area = new UiBounds(0, 0, columns * 18, height);
        }
        boolean frames = !single || blueprint != UiBlueprint.DEFAULT;
        parent.add(new ItemSlotGridElement(area, plan, segment, columns, frames, blueprint.style().slot()).visibleWhen(rule.visible()));
    }

    private static void mountSettings(AbsoluteLayer panel, UiBounds window, TabPaneElement pane, int page, String id, UiBlueprint blueprint, HatchUiActions actions) {
        var rule = blueprint.rule(Module.AUTO_IO.instanceId(id));
        int perColumn = Math.max(1, (window.height() - 2) / 74);
        int index = pane == null ? page : 0;
        var fallback = new UiBounds(window.width() + index / perColumn * 46, 4 + index % perColumn * 74, 44, 72);
        var area = rule.place(fallback, window.width(), blueprint.style().padding());
        if (area.width() < 44 || area.height() < 72 || rule.columns() != 0) {
            throw new IllegalArgumentException("Invalid IO panel");
        }
        var side = panel.add(new SidePanelElement(area));
        side.visibleWhen(source -> (pane == null || pane.active() == page) && blueprint.rule(id).visible().test(source) && rule.visible().test(source));
        side.add(new GradientRectElement(UiLayer.BEHIND_SLOTS, new UiBounds(0, 0, area.width(), area.height()), 0xFFC6C6C6));
        side.add(new CustomDrawElement(UiLayer.FOREGROUND, new UiBounds(2, 2, 40, 10), c -> {
            c.graphics().drawString(c.font(), c.font().plainSubstrByWidth(id, 40), 0, 0, 0xFF404040, false);
            if (c.hovered()) {
                c.tooltip(List.of(Component.literal(id)));
            }
        }));
        var faces = side.add(new GridLayout(2, 13, 2, 19, 13, 1));
        for (var face : Direction.values()) {
            String prefix = Module.AUTO_IO.instanceId(id) + ".";
            var toggle = actions.buttons().get(prefix + face.getName());
            int bit = 1 << face.get3DDataValue();
            faces.add(new CustomDrawElement(UiLayer.FOREGROUND, new UiBounds(0, 0, 19, 13), c -> {
                boolean enabled = (c.bindings().integer(prefix + "mask") & bit) != 0;
                c.graphics().fill(0, 0, 19, 13, enabled ? 0xFF347968 : 0xFF707070);
                c.graphics().drawCenteredString(c.font(), face.getName().substring(0, 1).toUpperCase(Locale.ROOT), 9, 2, toggle.enabled().getAsBoolean() ? 0xFFFFFFFF : 0xFFAAAAAA);
                if (c.hovered()) {
                    c.tooltip(List.of(Component.literal(id + " / " + face.getName())));
                }
            }, (event, source, ignored) -> toggle.press(event)));
        }
        var group = actions.buttons().get(Module.GROUP.instanceId(id) + ".open");
        if (group != null) {
            side.add(new CustomDrawElement(UiLayer.FOREGROUND, new UiBounds(2, 56, 39, 14), c -> {
                c.graphics().fill(0, 0, 39, 14, 0xFF606B76);
                String value = c.bindings().get(Module.GROUP.instanceId(id) + ".value").text();
                c.graphics().drawCenteredString(c.font(), c.font().plainSubstrByWidth("#" + value, 38), 19, 3, 0xFFFFFFFF);
                if (c.hovered()) {
                    c.tooltip(List.of(Component.translatable("menu.mmcece.group.title"), Component.literal(value)));
                }
            }, (event, source, ignored) -> group.press(event)));
        }
    }
}
