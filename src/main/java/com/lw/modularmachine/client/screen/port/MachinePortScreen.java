package com.lw.modularmachine.client.screen.port;

import com.lw.modularmachine.client.screen.InputGroupWidgets;
import com.lw.modularmachine.client.screen.LegacyGuiScrollbar;
import com.lw.modularmachine.client.screen.SlotGrid;
import com.lw.modularmachine.client.ui.AbsoluteLayer;
import com.lw.modularmachine.client.ui.CustomDrawElement;
import com.lw.modularmachine.client.ui.GradientRectElement;
import com.lw.modularmachine.client.ui.ItemSlotGridElement;
import com.lw.modularmachine.client.ui.PortUiAutoAssembler;
import com.lw.modularmachine.client.ui.TextureRegionElement;
import com.lw.modularmachine.client.ui.UiBlueprint;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.client.ui.UiRoot;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.menu.module.UiBindingValue;
import com.lw.modularmachine.menu.port.MachinePortMenu;
import com.lw.modularmachine.menu.port.PortMenuModules;
import com.lw.modularmachine.network.gui.MenuModuleNetwork;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;

public final class MachinePortScreen extends PortAutoIoScreen<MachinePortMenu> {

    private static final SlotGrid GRID = new SlotGrid(17, 8, MachinePortMenu.GRID_COLUMNS, MachinePortMenu.VISIBLE_ROWS);
    private int pressedMouseButtons;
    private PortUiAutoAssembler.Screen assembled;

    public MachinePortScreen(MachinePortMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, backgroundTexture(menu), 166);
        inventoryLabelY = 72;
    }

    @Override
    protected void init() {
        super.init();
        pressedMouseButtons = 0;
        if (menu.canGroupInput()) {
            addRenderableWidget(InputGroupWidgets.entry(menu.containerId, leftPos + imageWidth, topPos + 4));
        }
        if (uiRoot != null) {
            uiRoot.clearFocus();
        }
        var assembler = PortUiAutoAssembler.DEFAULT;
        var combined = menu.combinedSlots();
        if (combined != null || assembler.blueprint(menu.definition()) != UiBlueprint.DEFAULT) {
            assembled = assembler.assemble(menu.definition(), menu.moduleView().descriptors(), menu.slotPlan(), bindings(),
                    (index, id, data) -> MenuModuleNetwork.send(menu.moduleView(), index, id, data), leftPos, topPos, combined == null ? null : combined.channels());
            uiRoot = assembled.root();
            syncSlots();
            if (combined == null) {
                mountAutoIo(assembled.panel());
            }
            return;
        }
        var screen = new AbsoluteLayer(new UiBounds(0, 0, width, height), false);
        var panel = screen.add(new AbsoluteLayer(new UiBounds(leftPos, topPos, imageWidth, imageHeight), false));
        uiRoot = new UiRoot(screen, bindings(), (index, id, data) -> MenuModuleNetwork.send(menu.moduleView(), index, id, data));
        panel.add(new TextureRegionElement(UiLayer.BACKGROUND, new UiBounds(0, 0, imageWidth, imageHeight),
                new GuiTextures.Atlas(background, 256, 256), 0, 0));
        if (!menu.legacyLayout()) {
            mountGrid(panel);
        }
        mountAutoIo(screen);
    }

    private void syncSlots() {
        if (assembled != null && menu.positionSlots(assembled.positions())) {
            hoveredSlot = null;
            quickCraftSlots.clear();
            isQuickCrafting = false;
            clearDraggingState();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        syncSlots();
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    public UiBindingSource bindings() {
        if (menu.combinedSlots() != null) {
            return menu.moduleView();
        }
        return key -> switch (key) {
            case "port.slots" -> new UiBindingValue.LongValue(menu.portSlots());
            case "port.scroll_row" -> new UiBindingValue.LongValue(menu.scrollRow());
            case "port.max_scroll_row" -> new UiBindingValue.LongValue(menu.maximumScrollRow());
            case "auto_io.open" -> new UiBindingValue.BooleanValue(isAutoIoPanelOpen());
            case "auto_io.mask", "auto_io.editable" -> {
                var value = menu.moduleView().get(key);
                yield value == UiBindingValue.EMPTY ? new PortMenuModules.Faces(menu.autoIoMask(), menu.mayEditAutoIo())
                        .get(key.substring("auto_io.".length())) : value;
            }
            default -> UiBindingValue.EMPTY;
        };
    }

    private static ResourceLocation backgroundTexture(MachinePortMenu menu) {
        String name = "inventory_ludicrous.png";
        if (menu.combinedSlots() == null && menu.legacyLayout()) {
            name = switch (menu.tierName()) {
                case "tiny", "small", "normal", "reinforced", "big", "huge", "ludicrous" -> "inventory_" + menu.tierName() + ".png";
                default -> "inventory_normal.png";
            };
        }

        return ResourceLocation.fromNamespaceAndPath("mmcece", "textures/gui/" + name);
    }

    private void mountGrid(AbsoluteLayer panel) {
        panel.add(new CustomDrawElement(UiLayer.BEHIND_SLOTS, new UiBounds(0, 0, imageWidth, imageHeight), context -> {
            int first = context.bindings().integer("port.scroll_row") * MachinePortMenu.GRID_COLUMNS;
            int slots = context.bindings().integer("port.slots");
            for (int cell = Math.max(0, slots - first); cell < MachinePortMenu.VISIBLE_SLOTS; cell++) {
                var area = GRID.cellBounds(cell);
                context.graphics().fill(area.left() - 1, area.top() - 1, area.right() + 1, area.bottom() + 1, 0xFFC6C6C6);
            }
        }));
        if (menu.maximumScrollRow() > 0) {
            var track = new UiBounds(164, 8, 4, 70);
            panel.add(new GradientRectElement(UiLayer.BEHIND_SLOTS, track, 0xFF8B8B8B));
            int thumbHeight = Math.max(8, track.height() * MachinePortMenu.VISIBLE_ROWS / menu.rows());
            panel.add(new CustomDrawElement(UiLayer.FOREGROUND, track, context -> {
                int offset = LegacyGuiScrollbar.thumbOffset(context.bindings().integer("port.scroll_row"),
                        context.bindings().integer("port.max_scroll_row"), track.height(), thumbHeight);
                context.graphics().fill(0, offset, track.width(), offset + thumbHeight, 0xFFEEEEEE);
            }));
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (assembled != null && menu.combinedSlots() != null) {
            return pressedMouseButtons != 0 || isQuickCrafting || super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
        }
        if (isAutoIoPanelOpen()) {
            return true;
        }
        boolean overGrid = assembled == null ? isHovering(16, 7, 154, 72, mouseX, mouseY) : uiRoot.layout().stream().anyMatch(p -> p.element() instanceof ItemSlotGridElement && p.clip() != null && p.clip().contains(mouseX, mouseY));
        if (menu.maximumScrollRow() == 0 || scrollY == 0 || !overGrid) {
            return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
        }
        if (pressedMouseButtons != 0 || isQuickCrafting || minecraft.gameMode == null) {
            return true;
        }
        int next = Math.max(0, Math.min(menu.maximumScrollRow(), menu.scrollRow() + (scrollY > 0 ? -1 : 1)));
        if (menu.scrollTo(next)) {
            hoveredSlot = null;
            quickCraftSlots.clear();
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, menu.scrollButton(next));
        }

        return true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button >= 0 && button < Integer.SIZE) {
            pressedMouseButtons |= 1 << button;
        }

        syncSlots();
        boolean handled = super.mouseClicked(mouseX, mouseY, button);
        syncSlots();
        return handled;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button >= 0 && button < Integer.SIZE) {
            pressedMouseButtons &= ~(1 << button);
        }

        return super.mouseReleased(mouseX, mouseY, button);
    }
}
