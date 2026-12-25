package com.lw.modularmachine.client.screen.port;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.client.controller.MachineControllerStatusClient;
import com.lw.modularmachine.client.resource.ChemicalDisplay;
import com.lw.modularmachine.client.screen.InputGroupWidgets;
import com.lw.modularmachine.client.ui.PortUiAutoAssembler;
import com.lw.modularmachine.client.ui.UiBlueprint;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.UiBindingValue;
import com.lw.modularmachine.menu.port.MachineResourceMenu;
import com.lw.modularmachine.menu.port.PortMenuModules;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;
import com.lw.modularmachine.util.client.gui.GuiTextures;
import com.lw.modularmachine.util.minecraft.energy.EnergyDisplay;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;

public final class MachineResourceScreen extends PortAutoIoScreen<MachineResourceMenu> {

    private static final GuiTextures.Atlas BAR = new GuiTextures.Atlas(
            ResourceLocation.fromNamespaceAndPath("mmcece", "textures/gui/guibar.png"),
            256,
            256);
    private static final ScreenRectangle GAUGE = new ScreenRectangle(15, 10, 20, 61);

    public MachineResourceScreen(MachineResourceMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, BAR.texture(), 166);
        MachineControllerStatusClient.attach(this);
        inventoryLabelY = 72;
    }

    @Override
    protected void init() {
        super.init();
        var definition = menu.port().definition();
        var assembler = PortUiAutoAssembler.DEFAULT;
        if (assembler.blueprint(definition) != UiBlueprint.DEFAULT) {
            var screen = assembler.assemble(definition, PortMenuModules.descriptors(definition), new SlotPlan(List.of()), key -> {
                if (key.equals("auto_io.open")) {
                    return new UiBindingValue.BooleanValue(isAutoIoPanelOpen());
                }
                var status = menu.status();
                String prefix = "gauge_" + definition.singleChannel().id() + ".";
                if (status == null || !key.startsWith(prefix)) {
                    return UiBindingValue.EMPTY;
                }
                return new PortMenuModules.Reading(status.amount(), status.capacity(), gaugeTooltip(status).getFirst().getString()).get(key.substring(prefix.length()));
            }, (module, action, data) -> interact(), leftPos, topPos, null);
            uiRoot = screen.root();
            mountAutoIo(screen.panel());
        }
        if (menu.port().resources().configuration().canGroupInput()) {
            addRenderableWidget(InputGroupWidgets.entry(menu.containerId, leftPos + imageWidth, topPos + 4));
        }
    }

    @Override
    protected void drawPanelContents(GuiGraphics graphics, GuiPanelDraw panel) {
        drawGaugeFill(graphics);
        BAR.draw(graphics, GAUGE.left(), GAUGE.top(), 176, 0, GAUGE.width(), GAUGE.height());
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
        int x = GAUGE.left(), y = GAUGE.bottom() - filled;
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

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (uiRoot != null || isAutoIoPanelOpen()) {
            return super.mouseClicked(mouseX, mouseY, button);
        }
        if (button == 0 && (menu.port().resources().kind().resource() == ResourceType.FLUID || menu.port().resources().kind().resource() == ResourceType.CHEMICAL) && GAUGE.containsPoint((int) Math.floor(mouseX - leftPos), (int) Math.floor(mouseY - topPos))) {
            if (interact()) {
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private boolean interact() {
        var player = Minecraft.getInstance().player;
        if (player != null) {
            InteractionHand hand = !player.getMainHandItem()
                    .isEmpty() ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
            if (!player.getItemInHand(hand).isEmpty()) {
                PacketDistributor.sendToServer(
                        new MachinePayloads.ResourcePortActionPayload(
                                MachinePayloads.RESOURCE_PROTOCOL_VERSION,
                                menu.port().getBlockPos(),
                                hand));
                return true;
            }
        }
        return false;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        if (uiRoot != null || isAutoIoPanelOpen() || !GAUGE.containsPoint(mouseX - leftPos, mouseY - topPos)) {
            return;
        }
        var status = menu.status();
        if (status == null) {
            return;
        }
        graphics.renderComponentTooltip(font, gaugeTooltip(status), mouseX, mouseY);
    }

    private static List<Component> gaugeTooltip(MachinePayloads.ResourcePortStatusPayload status) {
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
