package com.lw.modularmachine.client.screen.hatch;

import com.lw.modularmachine.client.screen.LegacyGuiScrollbar;
import com.lw.modularmachine.client.screen.SlotGrid;
import com.lw.modularmachine.client.ui.AbsoluteLayer;
import com.lw.modularmachine.client.ui.CustomDrawElement;
import com.lw.modularmachine.client.ui.GradientRectElement;
import com.lw.modularmachine.client.ui.HatchUiActions;
import com.lw.modularmachine.client.ui.HatchUiAutoAssembler;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.menu.PlayerInventorySlots.Position;
import com.lw.modularmachine.menu.hatch.MachineHatchMenu;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.menu.module.UiBindingValue;
import com.lw.modularmachine.network.gui.MenuModuleNetwork;

import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

import java.util.Map;

public final class MachineHatchScreen extends HatchAutoIoScreen<MachineHatchMenu> {

    private static final SlotGrid GRID = new SlotGrid(17, 8, MachineHatchMenu.GRID_COLUMNS, MachineHatchMenu.VISIBLE_ROWS);

    public MachineHatchScreen(MachineHatchMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    @Override
    protected HatchUiAutoAssembler.Host host() {
        var combined = menu.combinedSlots();
        var definition = menu.definition();
        if (combined == null) {
            var items = Map.of(definition.singleChannel().id(), menu.slotPlan().segment(0));
            return new HatchUiAutoAssembler.Host(menu.hatchId(), definition, menu.slotPlan(), items, bindings(), singleActions(definition, null));
        }
        var view = menu.moduleView();
        var actions = HatchUiActions.combined(definition, view.descriptors(), view,
                (index, id, data) -> MenuModuleNetwork.send(view, index, id, data), this::mayAct, this::holdingItem, settingsAction());
        return new HatchUiAutoAssembler.Host(menu.hatchId(), definition, menu.slotPlan(), combined.channels(), bindings(), actions);
    }

    @Override
    protected void publish(Map<Integer, Position> slots) {
        int row = -1;
        if (menu.combinedSlots() == null && menu.maximumScrollRow() > 0) {
            row = MachineHatchMenu.windowRow(slots.keySet(), menu.hatchSlots());
        }
        super.publish(slots);
        if (row >= 0 && minecraft.gameMode != null && menu.scrollTo(row)) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, menu.scrollButton(row));
        }
    }

    public UiBindingSource bindings() {
        if (menu.combinedSlots() != null) {
            var view = menu.moduleView();
            return key -> "auto_io.open".equals(key) ? autoIoBinding(key) : view.get(key);
        }
        return key -> switch (key) {
            case "port.slots" -> new UiBindingValue.LongValue(menu.hatchSlots());
            case "port.scroll_row" -> new UiBindingValue.LongValue(menu.scrollRow());
            case "port.max_scroll_row" -> new UiBindingValue.LongValue(menu.maximumScrollRow());
            case "auto_io.mask", "auto_io.editable" -> {
                var value = menu.moduleView().get(key);
                yield value == UiBindingValue.EMPTY ? autoIoBinding(key) : value;
            }
            default -> autoIoBinding(key);
        };
    }

    @Override
    protected void mountLegacy(AbsoluteLayer panel) {
        if (menu.legacyLayout()) {
            return;
        }
        panel.add(new CustomDrawElement(UiLayer.BEHIND_SLOTS, new UiBounds(0, 0, panel.bounds().width(), panel.bounds().height()), context -> {
            int first = context.bindings().integer("port.scroll_row") * MachineHatchMenu.GRID_COLUMNS;
            int slots = context.bindings().integer("port.slots");
            for (int cell = Math.max(0, slots - first); cell < MachineHatchMenu.VISIBLE_SLOTS; cell++) {
                var area = GRID.cellBounds(cell);
                context.graphics().fill(area.left() - 1, area.top() - 1, area.right() + 1, area.bottom() + 1, 0xFFC6C6C6);
            }
        }));
        if (menu.maximumScrollRow() > 0) {
            var track = new UiBounds(164, 8, 4, 70);
            panel.add(new GradientRectElement(UiLayer.BEHIND_SLOTS, track, 0xFF8B8B8B));
            int thumbHeight = Math.max(8, track.height() * MachineHatchMenu.VISIBLE_ROWS / menu.rows());
            panel.add(new CustomDrawElement(UiLayer.FOREGROUND, track, context -> {
                int offset = LegacyGuiScrollbar.thumbOffset(context.bindings().integer("port.scroll_row"),
                        context.bindings().integer("port.max_scroll_row"), track.height(), thumbHeight);
                context.graphics().fill(0, offset, track.width(), offset + thumbHeight, 0xFFEEEEEE);
            }));
        }
    }
}
