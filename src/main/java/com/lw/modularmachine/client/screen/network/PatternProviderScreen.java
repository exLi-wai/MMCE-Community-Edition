package com.lw.modularmachine.client.screen.network;

import com.lw.modularmachine.client.screen.AuxiliaryScreen;
import com.lw.modularmachine.client.screen.SlotGrid;
import com.lw.modularmachine.client.ui.BoundTooltipElement;
import com.lw.modularmachine.client.ui.ContainerUiAssembler;
import com.lw.modularmachine.client.ui.CustomDrawElement;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiEvent;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.client.ui.UiRenderContext;
import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.UiBindingPredicate;
import com.lw.modularmachine.menu.module.UiBindingValue;
import com.lw.modularmachine.menu.network.PatternProviderMenu;
import com.lw.modularmachine.network.hatch.PatternProviderPayloads;
import com.lw.modularmachine.network.hatch.PatternProviderPayloads.Operation;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.lw.modularmachine.menu.network.PatternProviderMenu.PATTERN_SLOTS;
import static com.lw.modularmachine.menu.network.PatternProviderMenu.RETURN_SLOTS;
import static com.lw.modularmachine.network.hatch.PatternProviderPayloads.ALL_SLOTS;
import static com.lw.modularmachine.network.hatch.PatternProviderPayloads.VISIBLE_ROWS;

/** Pattern and independent inventory slots stay physical. The server pages the 3 x 7 cache separately. */
public final class PatternProviderScreen extends AuxiliaryScreen<PatternProviderMenu> {

    private static final GuiTextures.Atlas ATLAS = new GuiTextures.Atlas(
            ResourceLocation.fromNamespaceAndPath("mmcece", "textures/gui/mepatternprovider.png"), 256, 256);
    private static final UiBounds PATTERNS = new UiBounds(7, 27, 162, 72);
    private static final UiBounds CACHE = new UiBounds(180, 27, 69, 126);
    private static final SlotGrid CACHE_SLOTS = SlotGrid.fromFrame(0, 0, PatternProviderPayloads.COLUMNS, VISIBLE_ROWS);
    private static final GuiTextures.SlotFrame CACHE_FRAME = GuiTextures.SlotFrame.atlas(ATLAS, 220, 232);
    private static final SlotGrid FLUID = new SlotGrid(0, 0, 1, 1);
    private static final UiBounds TRACK = new UiBounds(60, 1, 9, 124);
    private UiBindingPredicate cacheVisible;
    private boolean draggingScroll;

    public PatternProviderScreen(PatternProviderMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, ATLAS.texture(), 256, 196, PatternProviderMenu.DEFAULT_TEMPLATE);
        inventoryLabelX = 7;
        inventoryLabelY = 101;
    }

    public static void receive(PatternProviderPayloads.Status status) {
        var player = Minecraft.getInstance().player;
        if (player != null && player.containerMenu instanceof PatternProviderMenu menu) {
            menu.acceptStatus(status);
        }
    }

    @Override
    protected Set<String> controls() {
        return Set.of("title", "inventory_title", "cache_title", "independent_title", "pattern.slots", "pattern.returns",
                "pattern.cache", "pattern.fluid", "pattern.return_all", "pattern.info");
    }

    @Override
    protected UiBindingValue binding(String key) {
        var status = menu.status();
        var snapshot = status == null ? null : status.snapshot();
        return switch (key) {
            case "pattern.ready" -> new UiBindingValue.BooleanValue(status != null);
            case "pattern.editable" -> new UiBindingValue.BooleanValue(editable());
            case "pattern.pattern_slots" -> new UiBindingValue.LongValue(PATTERN_SLOTS);
            case "pattern.return_slots" -> new UiBindingValue.LongValue(RETURN_SLOTS);
            case "pattern.selected_slot" -> snapshot == null ? UiBindingValue.EMPTY : new UiBindingValue.LongValue(snapshot.selectedSlot());
            case "pattern.filtered" -> snapshot == null ? UiBindingValue.EMPTY : new UiBindingValue.BooleanValue(snapshot.selectedSlot() != ALL_SLOTS);
            case "pattern.first_row" -> snapshot == null ? UiBindingValue.EMPTY : new UiBindingValue.LongValue(snapshot.firstRow());
            case "pattern.total_rows" -> snapshot == null ? UiBindingValue.EMPTY : new UiBindingValue.LongValue(snapshot.totalRows());
            case "pattern.entry_count" -> snapshot == null ? UiBindingValue.EMPTY : new UiBindingValue.LongValue(snapshot.entries().size());
            case "pattern.fluid_amount" -> snapshot == null ? UiBindingValue.EMPTY : new UiBindingValue.LongValue(snapshot.fluidAmount());
            case "pattern.fluid_capacity" -> snapshot == null ? UiBindingValue.EMPTY : new UiBindingValue.LongValue(snapshot.fluidCapacity());
            default -> UiBindingValue.EMPTY;
        };
    }

    private boolean editable() {
        return menu.status() != null && menu.status().editable();
    }

    @Override
    protected Map<String, Action> actions() {
        return Map.of(
                "pattern.return_all", new Action(this::editable, () -> request(Operation.RETURN_ALL)),
                "pattern.fluid_container", new Action(this::editable, () -> request(Operation.FLUID_CONTAINER)),
                "pattern.select_all", new Action(() -> menu.status() != null && menu.status().snapshot().selectedSlot() != ALL_SLOTS,
                        () -> menu.request(Operation.SELECT_SLOT, ALL_SLOTS, 0)),
                "pattern.scroll_up", new Action(() -> menu.status() != null && menu.status().snapshot().firstRow() > 0, () -> scroll(-1)),
                "pattern.scroll_down", new Action(() -> menu.status() != null && menu.status().snapshot().firstRow() < maxRow(), () -> scroll(1)));
    }

    private void request(Operation operation) {
        menu.request(operation, menu.status().snapshot().selectedSlot(), 0);
    }

    @Override
    protected void mount(ContainerUiAssembler ui, SlotPlan plan, Map<String, Action> actions) {
        ui.grid("pattern.slots", PATTERNS, plan, 0, 9);
        ui.grid("pattern.returns", new UiBounds(180, 171, 36, 18), plan, PATTERN_SLOTS, RETURN_SLOTS);
        mountPatterns(ui);
        mountCache(ui);
        mountFluid(ui, actions.get("pattern.fluid_container"));
        mountIcon(ui, "pattern.return_all", new UiBounds(215, 7, 16, 16), 176, 194, actions.get("pattern.return_all"),
                List.of(Component.translatable("menu.mmcece.pattern.return"), Component.translatable("menu.mmcece.pattern.return.description")));
        mountIcon(ui, "pattern.info", new UiBounds(240, 157, 9, 11), 230, 241, null,
                List.of(Component.translatable("menu.mmcece.pattern.independent.description")));
        label(ui, "title", new UiBounds(7, 11, 162, 10), title);
        label(ui, "inventory_title", new UiBounds(7, 101, 162, 10), playerInventoryTitle);
        label(ui, "cache_title", new UiBounds(180, 11, 35, 10), Component.translatable("menu.mmcece.pattern.cached"));
        label(ui, "independent_title", new UiBounds(180, 158, 60, 10), Component.translatable("menu.mmcece.pattern.independent"));
    }

    @Override
    protected void installed(ContainerUiAssembler ui) {
        cacheVisible = ui.rule("pattern.cache").visible();
        draggingScroll = false;
    }

    @Override
    protected void syncUiSlots() {
        super.syncUiSlots();
        if (draggingScroll && !cacheVisible.test(this::binding)) {
            draggingScroll = false;
        }
    }

    private void label(ContainerUiAssembler ui, String id, UiBounds area, Component text) {
        ui.draw(id, area, UiLayer.FOREGROUND, c -> c.graphics().drawString(font, text, 0, 0, 0x404040, false));
    }

    private void mountIcon(ContainerUiAssembler ui, String id, UiBounds fallback, int normal, int hovered, Action action, List<Component> lines) {
        var area = fixed(ui, id, fallback);
        var rule = ui.rule(id);
        ui.panel().add(new CustomDrawElement(rule.layerOr(UiLayer.BEHIND_SLOTS), area,
                c -> ATLAS.draw(c.graphics(), 0, 0, c.hovered() ? hovered : normal, 214, area.width(), area.height()),
                (event, source, host) -> action != null && menu.status() != null && event.code() == 0 && action.press(event)).visibleWhen(rule.visible()));
        ui.panel().add(new BoundTooltipElement(UiLayer.OVERLAY, area, source -> lines).visibleWhen(rule.visible()));
    }

    private static UiBounds fixed(ContainerUiAssembler ui, String id, UiBounds fallback) {
        var area = ui.reserve(id, fallback);
        if (area.width() != fallback.width() || area.height() != fallback.height() || ui.rule(id).columns() != 0) {
            throw new IllegalArgumentException("Invalid provider control size for " + id);
        }
        return area;
    }

    private void mountPatterns(ContainerUiAssembler ui) {
        var rule = ui.rule("pattern.slots");
        var area = ui.place("pattern.slots", PATTERNS);
        var cells = NetworkResourceGrid.cells(area, rule.columns(), PATTERN_SLOTS);
        ui.panel().add(new CustomDrawElement(UiLayer.BEHIND_SLOTS, area, c -> {
            for (int index = 0; index < PATTERN_SLOTS; index++) {
                var cell = cells.contentBounds(index);
                NetworkHatchAmountWidgets.patternSlotBackground(c.graphics(), cell.left(), cell.top());
            }
        }, (event, source, host) -> {
            if (event.kind() != UiEvent.Kind.PRESS || event.code() != 0 || menu.status() == null) {
                return false;
            }
            int selected = cells.contentAt(event.x(), event.y(), PATTERN_SLOTS);
            if (selected < 0 || !menu.getCarried().isEmpty() || hasShiftDown()) {
                return false;
            }
            int filter = selected == menu.status().snapshot().selectedSlot() ? ALL_SLOTS : selected;
            menu.request(Operation.SELECT_SLOT, filter, 0);
            return true;
        }).visibleWhen(rule.visible()));
        ui.panel().add(new CustomDrawElement(UiLayer.OVERLAY, area, c -> {
            int index = cells.contentAt(c.mouseX(), c.mouseY(), PATTERN_SLOTS);
            if (index >= 0 && menu.status() != null && menu.getCarried().isEmpty() && !menu.getSlot(index).hasItem()) {
                c.tooltip(List.of(patternFilterHint(index)));
            }
        }).visibleWhen(rule.visible()));
    }

    @Override
    protected List<Component> getTooltipFromContainerItem(ItemStack stack) {
        var tooltip = new ArrayList<>(super.getTooltipFromContainerItem(stack));
        if (hoveredSlot != null && hoveredSlot.index < PATTERN_SLOTS) {
            tooltip.add(Component.empty());
            tooltip.add(patternFilterHint(hoveredSlot.index).withStyle(ChatFormatting.GRAY));
        }
        return tooltip;
    }

    private MutableComponent patternFilterHint(int slot) {
        boolean selected = menu.status() != null && menu.status().snapshot().selectedSlot() == slot;
        return Component.translatable(selected ? "menu.mmcece.pattern.select_all" : "menu.mmcece.pattern.select");
    }

    private void mountFluid(ContainerUiAssembler ui, Action action) {
        var area = fixed(ui, "pattern.fluid", new UiBounds(231, 171, 18, 18));
        var rule = ui.rule("pattern.fluid");
        var frame = ui.slotFrame(NetworkHatchAmountWidgets.AE_SLOT);
        var cell = FLUID.contentBounds(0);
        var contents = new UiBounds(area.x() + SlotGrid.INSET, area.y() + SlotGrid.INSET, cell.width(), cell.height());
        ui.panel().add(new CustomDrawElement(rule.layerOr(UiLayer.BEHIND_SLOTS), contents, c -> {
            frame.draw(c.graphics(), FLUID.frameBounds(0));
            if (menu.status() != null) {
                var snapshot = menu.status().snapshot();
                NetworkResourceDisplay.drawResource(c.graphics(), font, snapshot.fluid(), snapshot.fluidAmount(), cell, true);
            }
        }, (event, source, host) -> {
            if (event.kind() != UiEvent.Kind.PRESS || menu.status() == null || event.code() != 0 && event.code() != 1) {
                return false;
            }
            action.invoke();
            return true;
        }).visibleWhen(rule.visible()));
        ui.panel().add(new CustomDrawElement(UiLayer.FOREGROUND, contents, c -> {
            if (c.hovered()) {
                renderSlotHighlight(c.graphics(), 0, 0, 0);
            }
        }).visibleWhen(rule.visible()));
        ui.panel().add(new BoundTooltipElement(UiLayer.OVERLAY, contents, source -> fluidTooltip()).visibleWhen(rule.visible()));
    }

    private List<Component> fluidTooltip() {
        if (menu.status() == null) {
            return List.of();
        }
        var snapshot = menu.status().snapshot();
        var lines = new ArrayList<Component>();
        if (snapshot.fluid() != null) {
            lines.add(NetworkResourceDisplay.resourceName(snapshot.fluid()));
        }
        lines.add(Component.translatable("menu.mmcece.pattern.fluid", snapshot.fluidAmount(), snapshot.fluidCapacity()));
        lines.add(Component.translatable("menu.mmcece.pattern.fluid.description"));
        return lines;
    }

    private void mountCache(ContainerUiAssembler ui) {
        var area = fixed(ui, "pattern.cache", CACHE);
        var rule = ui.rule("pattern.cache");
        ui.panel().add(new CustomDrawElement(rule.layerOr(UiLayer.BEHIND_SLOTS), area, this::drawCache,
                (event, source, host) -> cacheInput(event)).visibleWhen(rule.visible()));
        ui.panel().add(new CustomDrawElement(UiLayer.FOREGROUND, area, c -> {
            int index = cacheEntryAt(c);
            if (index >= 0) {
                var cell = CACHE_SLOTS.contentBounds(index);
                renderSlotHighlight(c.graphics(), cell.left(), cell.top(), 0);
            }
        }).visibleWhen(rule.visible()));
        ui.panel().add(new CustomDrawElement(UiLayer.OVERLAY, area, c -> {
            int index = cacheEntryAt(c);
            if (index >= 0) {
                var entry = menu.status().snapshot().entries().get(index);
                var lines = new ArrayList<Component>();
                lines.add(NetworkResourceDisplay.resourceName(entry.resource()));
                lines.add(Component.translatable("menu.mmcece.pattern.amount", entry.amount()));
                lines.add(Component.translatable("menu.mmcece.pattern.slot", entry.slot() + 1));
                if (entry.retired()) {
                    lines.add(Component.translatable("menu.mmcece.pattern.retired"));
                }
                c.tooltip(lines);
            }
        }).visibleWhen(rule.visible()));
    }

    private void drawCache(UiRenderContext context) {
        if (menu.status() == null) {
            return;
        }
        var snapshot = menu.status().snapshot();
        var entries = snapshot.entries();
        for (int index = 0; index < entries.size(); index++) {
            var entry = entries.get(index);
            var cell = CACHE_SLOTS.contentBounds(index);
            CACHE_FRAME.draw(context.graphics(), CACHE_SLOTS.frameBounds(index));
            NetworkResourceDisplay.drawResource(context.graphics(), font, entry.resource(), entry.amount(), cell, true);
        }
        int maxRow = maxRow();
        int thumbY = maxRow == 0 ? 0 : (int) ((long) snapshot.firstRow() * 106 / maxRow);
        int thumbU = maxRow == 0 ? 209 : draggingScroll ? 198 : TRACK.contains(context.mouseX(), context.mouseY()) ? 187 : 176;
        ATLAS.draw(context.graphics(), TRACK.x(), TRACK.y() + thumbY, thumbU, 232, 9, 18);
    }

    private int cacheEntryAt(UiRenderContext context) {
        var status = menu.status();
        return status == null ? -1 : CACHE_SLOTS.contentAt(context.mouseX(), context.mouseY(), status.snapshot().entries().size());
    }

    private boolean cacheInput(UiEvent event) {
        if (menu.status() == null) {
            return false;
        }
        if (event.kind() == UiEvent.Kind.SCROLL) {
            scroll(-(int) Math.signum(event.dy()));
            return true;
        }
        if (event.code() != 0) {
            return false;
        }
        if (event.kind() == UiEvent.Kind.PRESS && TRACK.contains(event.x(), event.y())) {
            draggingScroll = true;
        } else if (event.kind() == UiEvent.Kind.RELEASE && draggingScroll) {
            draggingScroll = false;
            return true;
        } else if (event.kind() != UiEvent.Kind.DRAG || !draggingScroll) {
            return false;
        }
        int row = (int) Math.round(Math.clamp((event.y() - TRACK.y() - 9) / 106, 0, 1) * maxRow());
        menu.request(Operation.SCROLL, menu.status().snapshot().selectedSlot(), row);
        return true;
    }

    private int maxRow() {
        return Math.max(0, menu.status().snapshot().totalRows() - VISIBLE_ROWS);
    }

    private void scroll(int delta) {
        var snapshot = menu.status().snapshot();
        int row = Math.clamp((long) snapshot.firstRow() + delta, 0, maxRow());
        menu.request(Operation.SCROLL, snapshot.selectedSlot(), row);
    }
}
