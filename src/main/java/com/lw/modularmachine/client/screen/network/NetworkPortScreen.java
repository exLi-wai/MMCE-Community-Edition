package com.lw.modularmachine.client.screen.network;

import com.lw.modularmachine.client.screen.InputGroupWidgets;
import com.lw.modularmachine.client.screen.SlotGrid;
import com.lw.modularmachine.machine.network.NetworkPortResource;
import com.lw.modularmachine.menu.network.NetworkPortMenu;
import com.lw.modularmachine.network.port.NetworkPortPayloads;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;

import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Shared resource-specific interface configuration and legacy output-buffer
 * layout.
 */
public final class NetworkPortScreen extends AbstractContainerScreen<NetworkPortMenu> {

    private static final ResourceLocation INPUT_TEXTURE = ResourceLocation
            .fromNamespaceAndPath("mmcece", "textures/gui/interface.png");
    private static final ResourceLocation OUTPUT_TEXTURE = ResourceLocation
            .fromNamespaceAndPath("mmcece", "textures/gui/me_output.png");
    private static final SlotGrid CONFIG_SLOTS = new SlotGrid(8, 53, 9, 1);
    private final boolean input;
    private final SlotGrid bufferSlots;
    private final Button[] amountButtons = new Button[9];
    private NetworkPortAmountScreen amountScreen;
    private NetworkPortGhostPicker ghostPicker;
    private int selected;

    public NetworkPortScreen(NetworkPortMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        input = menu.port().resources().kind().isInput();
        bufferSlots = input ? new SlotGrid(8, 71, 9, 1) : new SlotGrid(8, 24, 9, 4);
        imageWidth = 176;
        imageHeight = input ? 207 : 195;
        titleLabelY = 8;
        inventoryLabelY = input ? 112 : 101;
    }

    public static void receive(NetworkPortPayloads.Status status) {
        var player = Minecraft.getInstance().player;
        if (player != null && player.containerMenu instanceof NetworkPortMenu menu) {
            menu.acceptStatus(status);
        }
    }

    @Override
    protected void init() {
        closeGhostPicker();
        super.init();
        if (input) {
            for (int index = 0; index < amountButtons.length; index++) {
                int slot = index;
                amountButtons[index] = addRenderableWidget(
                        NetworkPortAmountWidgets.gear(leftPos + 8 + index * 18, topPos + 35, () -> openAmount(slot)));
            }
            if (menu.port().resources().configuration().canGroupInput()) {
                addRenderableWidget(InputGroupWidgets.entry(menu.containerId, leftPos + imageWidth, topPos + 4));
            }
        }
        syncStatus();
        if (amountScreen != null) {
            amountScreen.init(minecraft, width, height);
        }
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        syncStatus();
        if (amountScreen != null) {
            amountScreen.tick();
        }
        if (ghostPicker != null && !ghostPicker.current()) {
            closeGhostPicker();
        }
    }

    private void syncStatus() {
        if (!input) {
            return;
        }
        var status = menu.status();
        for (int slot = 0; slot < amountButtons.length; slot++) {
            amountButtons[slot].visible = status != null && status.snapshot().rows().get(slot).configured() != null;
            amountButtons[slot].active = status != null && status.editable();
        }
    }

    private void openAmount(int slot) {
        var status = menu.status();
        if (status != null && status.editable() && status.snapshot().rows().get(slot).configured() != null) {
            selected = slot;
            amountScreen = new NetworkPortAmountScreen(menu, slot, () -> amountScreen = null);
            amountScreen.init(minecraft, width, height);
        }
    }

    private void request(NetworkPortPayloads.Operation operation, int value) {
        var status = menu.status();
        if (status != null && status.editable()) {
            menu.request(operation, selected, value);
        }
    }

    /**
     * Internal viewer bridge. Only the visible input configuration row accepts
     * ghosts.
     */
    public boolean canAcceptGhosts() {
        return !hasGhostPicker() && Minecraft.getInstance().screen == this && ghostRowEditable();
    }

    private boolean ghostRowEditable() {
        var client = Minecraft.getInstance();
        var status = menu.status();
        return input && amountScreen == null && client.player != null && client.player.containerMenu == menu && status != null && status.editable();
    }

    public Rect2i ghostArea(int slot) {
        var bounds = CONFIG_SLOTS.cellBounds(slot);
        return new Rect2i(leftPos + bounds.left(), topPos + bounds.top(), bounds.width(), bounds.height());
    }

    public int ghostSlotAt(int mouseX, int mouseY) {
        return input ? CONFIG_SLOTS.indexAt(mouseX - leftPos, mouseY - topPos) : -1;
    }

    public void acceptGhost(int slot, NetworkPortResource resource, UUID session, long revision) {
        if (canAcceptGhosts() && resource.kind() == menu.port().resources().kind().resource()) {
            menu.requestGhost(slot, resource, session, revision);
        }
    }

    boolean isGhostEditCurrent(UUID session, long revision) {
        var status = menu.status();
        return ghostRowEditable() && session.equals(status.session()) && revision == status.snapshot().configRevision();
    }

    public void chooseGhost(int slot, List<NetworkPortResource> candidates, UUID session, long revision) {
        if (hasGhostPicker() || minecraft.screen != this || !isGhostEditCurrent(session, revision) || candidates.isEmpty()) {
            return;
        }
        if (candidates.size() == 1) {
            acceptGhost(slot, candidates.getFirst(), session, revision);
        } else {
            ghostPicker = new NetworkPortGhostPicker(this, slot, candidates, session, revision);
        }
    }

    public boolean hasGhostPicker() {
        return ghostPicker != null;
    }

    public boolean isOverGhostPicker(int x, int y) {
        return ghostPicker != null && ghostPicker.contains(x, y);
    }

    public void renderGhostPicker(GuiGraphics graphics, int mouseX, int mouseY) {
        if (ghostPicker != null) {
            ghostPicker.render(graphics, mouseX, mouseY);
        }
    }

    void closeGhostPicker() {
        ghostPicker = null;
    }

    @Override
    public void removed() {
        closeGhostPicker();
        super.removed();
    }

    @Override
    public void onClose() {
        if (hasGhostPicker()) {
            closeGhostPicker();
        } else if (amountScreen != null) {
            amountScreen.onClose();
        } else {
            super.onClose();
        }
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (hasGhostPicker()) {
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                closeGhostPicker();
            }
            return true;
        }
        if (amountScreen != null) {
            return amountScreen.keyPressed(key, scanCode, modifiers);
        }

        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (ghostPicker != null) {
            return ghostPicker.mouseClicked(mouseX, mouseY, button);
        }
        if (amountScreen != null) {
            return amountScreen.mouseClicked(mouseX, mouseY, button);
        }
        int slot = ghostSlotAt((int) mouseX, (int) mouseY);
        if (slot >= 0 && (button == 0 || button == 1)) {
            selected = slot;
            if (button == 1) {
                request(NetworkPortPayloads.Operation.CLEAR, 0);
            } else if (!menu.getCarried().isEmpty()) {
                var status = menu.status();
                int target = status == null ? 1 : Math.max(1, status.snapshot().rows().get(slot).target());
                request(NetworkPortPayloads.Operation.SELECT_CARRIED, target);
            }
            return true;
        }

        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean charTyped(char value, int modifiers) {
        if (hasGhostPicker()) {
            return true;
        }
        return amountScreen == null ? super.charTyped(value, modifiers) : amountScreen.charTyped(value, modifiers);
    }

    @Override
    public boolean keyReleased(int key, int scanCode, int modifiers) {
        if (hasGhostPicker()) {
            return true;
        }
        return amountScreen == null ? super.keyReleased(key, scanCode, modifiers) : amountScreen
                .keyReleased(key, scanCode, modifiers);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (ghostPicker != null) {
            return ghostPicker.mouseReleased(x, y, button);
        }
        return amountScreen == null ? super.mouseReleased(x, y, button) : amountScreen.mouseReleased(x, y, button);
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (ghostPicker != null) {
            return ghostPicker.mouseDragged(x, y, button, dx, dy);
        }
        return amountScreen == null ? super.mouseDragged(x, y, button, dx, dy) : amountScreen
                .mouseDragged(x, y, button, dx, dy);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        if (ghostPicker != null) {
            return ghostPicker.mouseScrolled(x, y, scrollX, scrollY);
        }
        return amountScreen == null ? super.mouseScrolled(x, y, scrollX, scrollY) : amountScreen
                .mouseScrolled(x, y, scrollX, scrollY);
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        GuiPanelDraw.at(graphics, leftPos, topPos, 0, imageWidth, imageHeight, panel -> {
            panel.background(input ? INPUT_TEXTURE : OUTPUT_TEXTURE, 256, 256);
            var status = menu.status();
            if (status == null) {
                return;
            }
            var rows = status.snapshot().rows();
            for (int index = 0; index < rows.size(); index++) {
                var row = rows.get(index);
                if (input) {
                    var cell = CONFIG_SLOTS.cellBounds(index);
                    NetworkResourceDisplay
                            .drawResource(graphics, font, row.configured(), row.target(), cell.left(), cell.top(), true);
                }
                var cell = bufferSlots.cellBounds(index);
                NetworkResourceDisplay
                        .drawResource(graphics, font, row.buffered(), row.stored(), cell.left(), cell.top(), true);
            }
        });
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        super.renderLabels(graphics, mouseX, mouseY);
        if (input) {
            var status = menu.status();
            if (status != null) {
                String key = !status.snapshot().supported() ? "unsupported" : status.snapshot().active() ? "online" : "offline";
                graphics.drawString(font, Component.translatable("menu.mmcece.network." + key), 8, 97, 0x404040, false);
            }
        }
        var grid = resourceGrid(mouseY);
        int slot = grid.indexAt(mouseX - leftPos, mouseY - topPos);
        if (slot >= 0) {
            var cell = grid.cellBounds(slot);
            renderSlotHighlight(graphics, cell.left(), cell.top(), 0);
        }
    }

    private SlotGrid resourceGrid(int mouseY) {
        return input && mouseY - topPos < bufferSlots.y() ? CONFIG_SLOTS : bufferSlots;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (amountScreen != null) {
            amountScreen.render(graphics, mouseX, mouseY, partialTick);
            return;
        }
        if (ghostPicker != null) {
            // Draw the container without hover effects underneath the picker.
            super.render(graphics, -1, -1, partialTick);
            return;
        }
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
        var status = menu.status();
        if (status == null) {
            return;
        }
        var grid = resourceGrid(mouseY);
        int slot = grid.indexAt(mouseX - leftPos, mouseY - topPos);
        if (slot >= 0) {
            boolean configured = grid == CONFIG_SLOTS;
            var row = status.snapshot().rows().get(slot);
            var resource = configured ? row.configured() : row.buffered();
            long count = configured ? row.target() : row.stored();
            var tooltip = new ArrayList<Component>();
            if (resource != null) {
                tooltip.add(NetworkResourceDisplay.resourceName(resource));
                tooltip.add(
                        Component.translatable(
                                configured ? "menu.mmcece.network.target" : "menu.mmcece.network.stored",
                                Long.toString(count)));
            }
            if (configured) {
                tooltip.add(
                        Component.translatable(
                                "menu.mmcece.network.configure." + status.snapshot().resource().name().toLowerCase(Locale.ROOT)));
                tooltip.add(Component.translatable("menu.mmcece.network.clear"));
            }
            if (!tooltip.isEmpty()) {
                graphics.renderComponentTooltip(font, tooltip, mouseX, mouseY);
            }
        }
    }
}
