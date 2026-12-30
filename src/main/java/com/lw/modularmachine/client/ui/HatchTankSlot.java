package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.client.resource.ChemicalDisplay;
import com.lw.modularmachine.client.screen.SlotGrid;
import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.menu.module.UiBindingValue;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/** One virtual tank, with no physical inventory slot or shift-click route. */
final class HatchTankSlot extends UiElement {

    private static final SlotGrid GRID = SlotGrid.fromFrame(0, 0, 1, 1);
    private static final ScreenRectangle CELL = GRID.contentBounds(0);
    private final String key;
    private final boolean chemical;
    private final GuiTextures.SlotFrame frame;
    private final Action activate;

    HatchTankSlot(UiBounds bounds, String instance, ResourceType type, GuiTextures.SlotFrame frame, Action activate) {
        super(UiLayer.OVERLAY, bounds);
        this.key = instance + ".";
        this.chemical = type == ResourceType.CHEMICAL;
        this.frame = frame;
        this.activate = activate;
    }

    @Override
    public boolean input(UiEvent event, UiBindingSource bindings, UiRoot.Actions actions) {
        return activate.press(event);
    }

    @Override
    public void draw(UiRenderContext context) {
        var graphics = context.graphics();
        frame.draw(graphics, GRID.frameBounds(0));
        graphics.fill(CELL.left(), CELL.top(), CELL.right(), CELL.bottom(), 0x38000000);
        var bindings = context.bindings();
        long amount = bindings.longValue(key + "amount");
        long capacity = bindings.longValue(key + "capacity");
        String emptyKey = chemical ? "message.mmcece.chemical_empty" : "message.mmcece.fluid_empty";
        Component name = Component.translatable(emptyKey);
        if (amount > 0) {
            String resource = bindings.get(key + "resource").text();
            name = drawContents(context, resource, amount);
            GuiPanelDraw.slotQuantity(graphics, context.font(), amount, CELL);
        }
        if (context.hovered() && capacity > 0) {
            AbstractContainerScreen.renderSlotHighlight(graphics, CELL.left(), CELL.top(), 0);
            String format = chemical ? "message.mmcece.chemical_port" : "message.mmcece.fluid_port";
            context.tooltip(List.of(name, Component.translatable(format, amount, capacity)));
        }
    }

    private Component drawContents(UiRenderContext context, String resource, long amount) {
        var id = ResourceLocation.tryParse(resource);
        if (id == null || resource.isEmpty()) {
            return Component.literal(resource);
        }
        if (chemical) {
            var appearance = ChemicalDisplay.describe(new ChemicalStackData(id, amount));
            appearance.draw(context.graphics(), CELL.left(), CELL.top(), CELL.width(), CELL.height());
            return appearance.name();
        }
        if (!(context.bindings().get(key + "fluid") instanceof UiBindingValue.FluidValue fluid)) {
            return Component.literal(resource);
        }
        var stack = fluid.value();
        if (stack.isEmpty()) {
            return Component.literal(resource);
        }
        stack.setAmount((int) Math.min(amount, Integer.MAX_VALUE));
        GuiTextures.fluidSprite(context.graphics(), stack, CELL.left(), CELL.top(), CELL.width(), CELL.height());
        return stack.getHoverName();
    }
}
