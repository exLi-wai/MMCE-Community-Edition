package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.hatch.HatchFeatures.Module;
import com.lw.modularmachine.client.resource.HatchEnergyBar;
import com.lw.modularmachine.client.screen.InputGroupWidgets;
import com.lw.modularmachine.client.screen.SlotGrid;
import com.lw.modularmachine.client.ui.template.UiTemplateLoader;
import com.lw.modularmachine.machine.component.HatchChannelSpec;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.menu.PlayerInventorySlots.Position;
import com.lw.modularmachine.menu.hatch.HatchMenuModules;
import com.lw.modularmachine.menu.hatch.MachineHatchMenu;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.util.client.gui.GuiTextures;
import com.lw.modularmachine.util.client.gui.GuiTextures.SlotFrame;

import net.minecraft.resources.ResourceLocation;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/** Bind physical segments in definition order before sorting the presentation. */
public final class HatchUiAutoAssembler {

    public static final HatchUiAutoAssembler DEFAULT = new HatchUiAutoAssembler();
    private static final UiBounds PANEL = new UiBounds(0, 0, 176, 166);
    private static final String GROUP_CONTROL = "hatch.group";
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
            var ids = new HashSet<>(ContainerUiAssembler.PLAYER_CONTROLS);
            if (!definition.hasSingleChannel() && actions.buttons().containsKey(HatchMenuModules.INPUT_GROUP + ".open")) {
                ids.add(GROUP_CONTROL);
            }
            for (var channel : definition.channels()) {
                ids.add(channel.displayGroupId());
            }
            return ids;
        }
    }

    public record Screen(ContainerUiAssembler ui, TabPaneElement tabs, SlotPlan plan, boolean legacy, long generation) {

        public AbsoluteLayer panel() {
            return ui.panel();
        }

        public UiRoot root() {
            return ui.root();
        }

        public Map<Integer, Position> positions() {
            return root().slotPositions();
        }
    }

    /** Only the last step may publish slot views. A rejected tree and all its callbacks stay local. */
    public Screen assemble(Host host, int width, int height, Consumer<Screen> mount) {
        var templateId = host.definition().uiTemplate();
        var hatchId = host.hatchId();
        var fallback = UiBlueprint.DEFAULT;
        if (templateId != null) {
            fallback = overrides.getOrDefault(templateId, UiBlueprint.DEFAULT);
        }
        var base = overrides.getOrDefault(hatchId, fallback);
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
        var ui = new ContainerUiAssembler(blueprint, window, width, height, host.bindings(), host.actions().send());
        var panel = ui.panel();
        boolean single = host.definition().hasSingleChannel();
        boolean legacy = single && blueprint == UiBlueprint.DEFAULT;
        var channels = host.definition().channels();
        var groups = host.definition().displayGroups();
        var ordered = channels.stream().filter(c -> c.id().equals(c.displayGroupId())).sorted(Comparator.comparingInt(c -> blueprint.rule(c.id()).order())).toList();
        boolean tabs = switch (blueprint.layout()) {
            case AUTO -> ordered.size() > 1 && (ordered.size() != channels.size() || ordered.size() > 2 || ordered.getFirst().spec().kind().resource() == ordered.getLast().spec().kind().resource());
            case TABS -> true;
            case ABSOLUTE -> false;
        };
        boolean classic = classicItems(host);
        mountBackground(panel, window, host, blueprint, classic);
        int inventoryTop = ui.centeredPlayerSlots(host.plan());
        TabPaneElement pane = null;
        if (tabs) {
            pane = HatchChannelTab.mount(panel, ordered, inventoryTop);
        }
        int bar = 0;
        for (var channel : ordered) {
            String id = channel.id();
            var rule = blueprint.rule(id);
            AbsoluteLayer parent = panel;
            if (tabs) {
                parent = pane.page(id);
            }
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
                    reserveChannel(ui, parent, area);
                    mountItems(parent, host.plan(), segment, area, rule, blueprint, single, legacy && !classic);
                } else if (area != null) {
                    throw new IllegalArgumentException("Unbound channel " + id);
                }
            } else if (!legacy) {
                var group = groups.get(id);
                if (group.size() > 1) {
                    if (area == null) {
                        int top, bottom;
                        if (tabs) {
                            top = 1;
                            bottom = parent.bounds().height() - 1;
                        } else {
                            top = 7;
                            bottom = inventoryTop - 4;
                        }
                        area = new UiBounds(7, top, parent.bounds().width() - 14, bottom - top);
                    }
                    reserveChannel(ui, parent, area);
                    mountTankGrid(parent, host, group, area, rule, blueprint);
                    continue;
                }
                if (area == null) {
                    if (tabs && !single && type == ResourceType.ENERGY) {
                        var page = pane.bounds();
                        int x = Math.min(HatchEnergyBar.X - page.x(), page.width() - HatchEnergyBar.WIDTH);
                        int y = Math.max(2, HatchEnergyBar.Y - page.y());
                        int barHeight = Math.min(HatchEnergyBar.HEIGHT, page.height() - y - 2);
                        area = new UiBounds(x, y, HatchEnergyBar.WIDTH, barHeight);
                    } else {
                        area = gaugeArea(parent.bounds(), single, tabs, host.items().isEmpty(), bar, type);
                    }
                } else if (!single && type != ResourceType.ENERGY) {
                    if (area.width() < SlotGrid.PITCH || area.height() < SlotGrid.PITCH) {
                        throw new IllegalArgumentException("Tank slot does not fit");
                    }
                    area = new UiBounds(area.x(), area.y(), SlotGrid.PITCH, SlotGrid.PITCH);
                }
                bar++;
                reserveChannel(ui, parent, area);
                if (rule.columns() != 0) {
                    throw new IllegalArgumentException("Columns on a gauge");
                }
                var name = Module.GAUGE.instanceId(id);
                var action = host.actions().buttons().get(name + ".activate");
                UiElement control;
                if (single) {
                    BoundProgressBarElement.Direction direction;
                    if (area.width() > area.height()) {
                        direction = BoundProgressBarElement.Direction.LEFT_TO_RIGHT;
                    } else {
                        direction = BoundProgressBarElement.Direction.BOTTOM_TO_TOP;
                    }
                    int color = switch (channel.spec().kind()) {
                        case FLUID_INPUT, FLUID_OUTPUT -> 0xFF3286BC;
                        case ENERGY_INPUT, ENERGY_OUTPUT -> 0xFFCF4B36;
                        default -> 0xFF72A748;
                    };
                    control = new ResourceGaugeElement(area, name, direction, color, action);
                } else if (type == ResourceType.ENERGY) {
                    control = energyBar(area, name + ".");
                } else {
                    var frame = SlotFrame.select(false, blueprint.style().slot(), SlotFrame.VANILLA);
                    control = new HatchTankSlot(area, name, type, frame, action);
                }
                parent.add(control.visibleWhen(rule.visible()));
            }
        }
        if (!single) {
            mountGroup(ui, blueprint, host.actions());
        }
        blueprint.decorate().accept(panel);
        var result = new Screen(ui, pane, host.plan(), legacy, loader.generation());
        result.positions();
        return result;
    }

    private static boolean classicItems(Host host) {
        if (!host.definition().hasSingleChannel()) {
            return false;
        }
        var channel = host.definition().singleChannel();
        var segment = host.items().get(channel.id());
        return segment != null && channel.spec().classicItemLayout(segment.end(), segment.writableEnd());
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

    private static void reserveChannel(ContainerUiAssembler ui, AbsoluteLayer parent, UiBounds area) {
        if (parent == ui.panel()) {
            ui.reserve(area);
        } else {
            // Each tab has its own local coordinate space and a single channel.
            area.requireInside(parent.bounds().width(), parent.bounds().height());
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
            var grid = SlotGrid.forCount(columns, segment.end() - segment.start());
            return new UiBounds(first[0] - SlotGrid.INSET, first[1] - SlotGrid.INSET, grid.width(), grid.height());
        }
        if (tabs) {
            return new UiBounds(7, 2, parent.width() - 15, parent.height() - 5);
        }
        return single ? new UiBounds(16, 7, 154, 72) : new UiBounds(8, 7, parent.width() - 45, 72);
    }

    private static UiBounds gaugeArea(UiBounds parent, boolean single, boolean tabs, boolean onlyBars, int index, ResourceType type) {
        if (single) {
            if (tabs) {
                return new UiBounds((parent.width() - 20) / 2, 2, 20, parent.height() - 5);
            }
            return new UiBounds(HatchEnergyBar.X, HatchEnergyBar.Y, HatchEnergyBar.WIDTH, HatchEnergyBar.HEIGHT);
        }
        int width, height, top;
        if (type == ResourceType.ENERGY) {
            width = HatchEnergyBar.WIDTH;
            height = HatchEnergyBar.HEIGHT;
            top = 10;
        } else {
            width = SlotGrid.PITCH;
            height = SlotGrid.PITCH;
            top = 7;
        }
        if (tabs) {
            return new UiBounds((parent.width() - width) / 2, (parent.height() - height) / 2, width, height);
        }
        if (onlyBars) {
            int center = parent.width() / 2 + (index == 0 ? -32 : 32);
            return new UiBounds(center - width / 2, 40 - height / 2, width, height);
        }
        return new UiBounds(parent.width() - 30, top, width, height);
    }

    private static void mountTankGrid(AbsoluteLayer parent, Host host, List<HatchChannelSpec> group, UiBounds area, UiBlueprint.Rule rule, UiBlueprint blueprint) {
        var type = group.getFirst().spec().resource();
        int pitch = SlotGrid.PITCH;
        int columns = rule.columns() == 0 ? Math.min(group.size(), area.width() / pitch) : rule.columns();
        if (columns < 1 || columns > area.width() / pitch || pitch > area.height()) {
            throw new IllegalArgumentException("Tank grid does not fit");
        }
        int rows = Math.ceilDiv(group.size(), columns);
        if (rows * pitch > area.height()) {
            if (rule.columns() == 0) {
                columns = Math.max(1, (area.width() - ScrollViewElement.TRACK) / pitch);
                rows = Math.ceilDiv(group.size(), columns);
            }
            boolean track = columns * pitch + ScrollViewElement.TRACK <= area.width();
            var view = parent.add(new ScrollViewElement(area, rows * pitch, pitch, track));
            view.visibleWhen(rule.visible());
            parent = view.content();
            area = parent.bounds();
        }
        int left = area.x() + (area.width() - columns * pitch) / 2;
        int top = area.y() + (area.height() - rows * pitch) / 2;
        var frame = SlotFrame.select(false, blueprint.style().slot(), SlotFrame.VANILLA);
        for (int i = 0; i < group.size(); i++) {
            int x = left + i % columns * pitch;
            int y = top + i / columns * pitch;
            var name = Module.GAUGE.instanceId(group.get(i).id());
            var action = host.actions().buttons().get(name + ".activate");
            var control = new HatchTankSlot(new UiBounds(x, y, pitch, pitch), name, type, frame, action);
            parent.add(control.visibleWhen(rule.visible()));
        }
    }

    private static UiElement energyBar(UiBounds area, String prefix) {
        return new CustomDrawElement(UiLayer.OVERLAY, area, context -> {
            var source = context.bindings();
            long amount = source.longValue(prefix + "amount");
            long capacity = source.longValue(prefix + "capacity");
            HatchEnergyBar.draw(context.graphics(), amount, capacity, area.width(), area.height());
            if (context.hovered() && capacity > 0) {
                context.tooltip(HatchEnergyBar.tooltip(amount, capacity, source.longValue(prefix + "transfer_limit")));
            }
        }, (event, bindings, actions) -> event.kind() == UiEvent.Kind.PRESS);
    }

    private static void mountItems(AbsoluteLayer parent, SlotPlan plan, SlotPlan.Segment segment, UiBounds area, UiBlueprint.Rule rule, UiBlueprint blueprint, boolean single, boolean legacyScroll) {
        int size = segment.end() - segment.start();
        int columns = rule.columns() == 0 ? SlotGrid.fitting(area.width()) : rule.columns();
        if (columns < 1 || columns > SlotGrid.fitting(area.width()) || area.height() < SlotGrid.PITCH) {
            throw new IllegalArgumentException("Item grid does not fit");
        }
        int rows = SlotGrid.fitting(area.height());
        if (rule.columns() == 0 && !legacyScroll && size > rows * columns) {
            columns = Math.max(1, SlotGrid.fitting(area.width() - ScrollViewElement.TRACK));
        }
        if (single && size > MachineHatchMenu.VISIBLE_SLOTS) {
            rows = Math.min(rows, MachineHatchMenu.maximumViewRows(columns));
            if (rows == 0) {
                throw new IllegalArgumentException("Row exceeds v1 slot window");
            }
        }
        var grid = SlotGrid.forCount(columns, size);
        if (grid.rows() > rows) {
            var view = new UiBounds(area.x(), area.y(), area.width(), rows * SlotGrid.PITCH);
            boolean track = !legacyScroll && grid.width() + ScrollViewElement.TRACK <= area.width();
            var background = blueprint.style().scrollBackground();
            if (background != null) {
                parent.add(new NineSliceElement(UiLayer.BEHIND_SLOTS, view, background).visibleWhen(rule.visible()));
            }
            var viewport = parent.add(new ScrollViewElement(view, grid.height(), SlotGrid.PITCH, track));
            viewport.visibleWhen(rule.visible());
            parent = viewport.content();
            area = new UiBounds(0, 0, grid.width(), grid.height());
        }
        var frame = SlotFrame.select(single && blueprint == UiBlueprint.DEFAULT, blueprint.style().slot(), SlotFrame.VANILLA);
        parent.add(new ItemSlotGridElement(area, plan, segment, columns, frame).visibleWhen(rule.visible()));
    }

    private static void mountGroup(ContainerUiAssembler ui, UiBlueprint blueprint, HatchUiActions actions) {
        var group = actions.buttons().get(HatchMenuModules.INPUT_GROUP + ".open");
        if (group == null) {
            return;
        }
        var button = InputGroupWidgets.entry(group::invoke, 0, 0);
        var rule = ui.rule(GROUP_CONTROL);
        int windowWidth = ui.panel().bounds().width();
        var fallback = new UiBounds(windowWidth, 4, button.getWidth(), button.getHeight());
        var area = rule.place(fallback, windowWidth, blueprint.style().padding());
        if (area.width() < button.getWidth() || area.height() < 18 || rule.columns() != 0) {
            throw new IllegalArgumentException("Invalid input group panel");
        }
        button.setSize(area.width(), area.height());
        ui.widget(GROUP_CONTROL, area, button, group.enabled());
        ui.panel().add(new CustomDrawElement(UiLayer.OVERLAY, area, c -> {}, (event, source, ignored) -> group.press(event))
                .visibleWhen(rule.visible()).floating(false));
    }
}
