package com.lw.modularmachine.client.screen.network;

import com.lw.modularmachine.client.screen.SlotGrid;
import com.lw.modularmachine.client.ui.ContainerUiAssembler;
import com.lw.modularmachine.client.ui.CustomDrawElement;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiElement;
import com.lw.modularmachine.client.ui.UiEvent;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.client.ui.UiRenderContext;
import com.lw.modularmachine.client.ui.UiRoot;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.menu.network.NetworkHatchMenu;
import com.lw.modularmachine.util.client.gui.GuiTextures.SlotFrame;

import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Locale;
import java.util.function.BiPredicate;

/** Virtual rows never enter the menu slot list. Viewer targets and local input use the same 16px cells. */
final class NetworkResourceGrid extends UiElement {

    private final NetworkHatchMenu menu;
    private final SlotGrid grid;
    private final int count;
    private final SlotFrame frame;
    private final BiPredicate<Integer, UiEvent> edit;

    NetworkResourceGrid(ContainerUiAssembler ui, String id, UiBounds fallback, NetworkHatchMenu menu, int count, BiPredicate<Integer, UiEvent> edit) {
        super(ui.rule(id).layerOr(UiLayer.BEHIND_SLOTS), ui.reserve(id, fallback));
        this.menu = menu;
        this.count = count;
        this.edit = edit;
        frame = ui.slotFrame(NetworkHatchAmountWidgets.AE_SLOT);
        var rule = ui.rule(id);
        grid = cells(bounds(), rule.columns(), count);
        ui.panel().add(visibleWhen(rule.visible()));
        ui.panel().add(new CustomDrawElement(UiLayer.FOREGROUND, bounds(), this::highlight).visibleWhen(rule.visible()));
        ui.panel().add(new CustomDrawElement(UiLayer.OVERLAY, bounds(), this::tooltip).visibleWhen(rule.visible()));
    }

    static SlotGrid cells(UiBounds area, int columns, int count) {
        return SlotGrid.forCount(columns == 0 ? 9 : columns, count).requireFits(area.width(), area.height());
    }

    boolean configuration() {
        return edit != null;
    }

    int contentAt(double x, double y) {
        return grid.contentAt(x, y, count);
    }

    ScreenRectangle cell(int slot) {
        return grid.contentBounds(slot);
    }

    @Override
    public boolean input(UiEvent event, UiBindingSource bindings, UiRoot.Actions actions) {
        int index = contentAt(event.x(), event.y());
        return configuration() && index >= 0 && edit.test(index, event);
    }

    @Override
    public void draw(UiRenderContext context) {
        var status = menu.status();
        for (int index = 0; index < count; index++) {
            frame.draw(context.graphics(), grid.frameBounds(index));
            if (status != null) {
                var row = status.snapshot().rows().get(index);
                NetworkResourceDisplay.drawResource(context.graphics(), context.font(),
                        configuration() ? row.configured() : row.buffered(), configuration() ? row.target() : row.stored(), cell(index), true);
            }
        }
    }

    private void highlight(UiRenderContext context) {
        int index = contentAt(context.mouseX(), context.mouseY());
        if (index >= 0) {
            var cell = cell(index);
            AbstractContainerScreen.renderSlotHighlight(context.graphics(), cell.left(), cell.top(), 0);
        }
    }

    private void tooltip(UiRenderContext context) {
        int index = contentAt(context.mouseX(), context.mouseY());
        var status = menu.status();
        if (index < 0 || status == null) {
            return;
        }
        var row = status.snapshot().rows().get(index);
        var resource = configuration() ? row.configured() : row.buffered();
        var tooltip = new ArrayList<Component>();
        if (resource != null) {
            tooltip.add(NetworkResourceDisplay.resourceName(resource));
            tooltip.add(Component.translatable(configuration() ? "menu.mmcece.network.target" : "menu.mmcece.network.stored",
                    Long.toString(configuration() ? row.target() : row.stored())));
        }
        if (configuration()) {
            tooltip.add(Component.translatable("menu.mmcece.network.configure." + status.snapshot().resource().name().toLowerCase(Locale.ROOT)));
            tooltip.add(Component.translatable("menu.mmcece.network.clear"));
        }
        context.tooltip(tooltip);
    }
}
