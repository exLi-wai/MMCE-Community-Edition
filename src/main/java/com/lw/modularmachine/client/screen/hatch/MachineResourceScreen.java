package com.lw.modularmachine.client.screen.hatch;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.client.controller.MachineControllerStatusClient;
import com.lw.modularmachine.client.resource.ChemicalDisplay;
import com.lw.modularmachine.client.ui.AbsoluteLayer;
import com.lw.modularmachine.client.ui.CustomDrawElement;
import com.lw.modularmachine.client.ui.HatchUiAutoAssembler;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiEvent;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.menu.PlayerInventorySlots;
import com.lw.modularmachine.menu.hatch.HatchMenuModules;
import com.lw.modularmachine.menu.hatch.MachineResourceMenu;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.util.client.gui.GuiTextures;
import com.lw.modularmachine.util.minecraft.energy.EnergyDisplay;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;

import java.util.List;
import java.util.Map;

public final class MachineResourceScreen extends HatchAutoIoScreen<MachineResourceMenu> {

    private static final GuiTextures.Atlas BAR = new GuiTextures.Atlas(
            ResourceLocation.fromNamespaceAndPath("mmcece", "textures/gui/guibar.png"),
            256,
            256);
    private static final ScreenRectangle GAUGE = new ScreenRectangle(15, 10, 20, 61);

    public MachineResourceScreen(MachineResourceMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        MachineControllerStatusClient.attach(this);
    }

    @Override
    protected HatchUiAutoAssembler.Host host() {
        var definition = menu.hatch().definition();
        String prefix = "gauge_" + definition.singleChannel().id() + ".";
        var gauge = new Action(() -> mayAct() && holdingItem() && menu.status() != null, this::interact);
        return new HatchUiAutoAssembler.Host(menu.hatchId(), definition, PlayerInventorySlots.PLAYER_ONLY, Map.of(), key -> {
            var status = menu.status();
            if (status == null || !key.startsWith(prefix)) {
                return autoIoBinding(key);
            }
            String property = key.substring(prefix.length());
            String label = property.equals("label") ? gaugeTooltip(status).getFirst().getString() : "";
            return new HatchMenuModules.Reading(status.amount(), status.capacity(), label).get(property);
        }, singleActions(definition, gauge));
    }

    @Override
    protected void mountLegacy(AbsoluteLayer panel) {
        var area = new UiBounds(GAUGE.left(), GAUGE.top(), GAUGE.width(), GAUGE.height());
        panel.add(new CustomDrawElement(UiLayer.BEHIND_SLOTS, area, context -> {
            drawGaugeFill(context.graphics());
            BAR.draw(context.graphics(), 0, 0, 176, 0, GAUGE.width(), GAUGE.height());
        }, (event, source, actions) -> event.kind() == UiEvent.Kind.PRESS && event.code() == 0 && menu.hatch().resources().kind().resource() != ResourceType.ENERGY && interact()));
        panel.add(new CustomDrawElement(UiLayer.OVERLAY, area, context -> {
            if (!isAutoIoPanelOpen() && context.hovered() && menu.status() != null) {
                context.tooltip(gaugeTooltip(menu.status()));
            }
        }));
    }

    private void drawGaugeFill(GuiGraphics graphics) {
        var status = menu.status();
        if (status == null) {
            return;
        }
        int filled = fillPixels(status.amount(), status.capacity());
        if (filled == 0) {
            return;
        }
        int x = 0, y = GAUGE.height() - filled;
        if (status.kind().resource() == ResourceType.ENERGY) {
            BAR.draw(graphics, x, y, 196, GAUGE.height() - filled, GAUGE.width(), filled);
        } else if (status.kind().resource() == ResourceType.CHEMICAL) {
            if (!status.chemical().isEmpty()) {
                ChemicalDisplay.describe(status.chemical()).draw(graphics, x, y, GAUGE.width(), filled);
            }
        } else {
            var fluid = status.fluid();
            if (!fluid.isEmpty()) {
                GuiTextures.fluidSprite(graphics, fluid, x, y, GAUGE.width(), filled);
            }
        }
    }

    private static int fillPixels(long amount, long capacity) {
        return amount <= 0 || capacity <= 0 ? 0 : (int) Math.min(GAUGE.height(), Math.ceil((double) amount * GAUGE.height() / capacity));
    }

    private boolean interact() {
        var player = Minecraft.getInstance().player;
        if (player != null) {
            InteractionHand hand = !player.getMainHandItem()
                    .isEmpty() ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
            if (!player.getItemInHand(hand).isEmpty()) {
                MachineNetwork.sendToServer(
                        MachinePayloads.RESOURCE_ACTION_TYPE,
                        new MachinePayloads.ResourceHatchActionPayload(
                                MachinePayloads.RESOURCE_PROTOCOL_VERSION,
                                menu.hatch().getBlockPos(),
                                hand));
                return true;
            }
        }
        return false;
    }

    private static List<Component> gaugeTooltip(MachinePayloads.ResourceHatchStatusPayload status) {
        if (status.kind().resource() == ResourceType.ENERGY) {
            return List.of(
                    Component.translatable(
                            "message.mmcece.energy_port_unit",
                            EnergyDisplay.format(status.amount()),
                            EnergyDisplay.format(status.capacity()),
                            EnergyDisplay.format(status.transferLimit()),
                            EnergyDisplay.unitComponent()));
        }
        if (status.kind().resource() == ResourceType.CHEMICAL) {
            return List.of(
                    ChemicalDisplay.describe(status.chemical()).name(),
                    Component.translatable("message.mmcece.chemical_port", status.amount(), status.capacity()));
        }
        var fluid = status.fluid();
        return List.of(
                fluid.isEmpty() ? Component.translatable("message.mmcece.fluid_empty") : fluid.getHoverName(),
                Component.translatable("message.mmcece.fluid_port", fluid.getAmount(), status.capacity()));
    }
}
