package com.lw.modularmachine.client.screen.network;

import com.lw.modularmachine.client.screen.IntegerFields;
import com.lw.modularmachine.client.screen.SlotGrid;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.menu.network.NetworkHatchMenu;
import com.lw.modularmachine.network.hatch.NetworkHatchPayloads;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;
import com.lw.modularmachine.util.client.gui.GuiTextures.Atlas;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import org.lwjgl.glfw.GLFW;

import java.util.UUID;

/**
 * A separate quantity page hosted by the existing container screen. Switching
 * pages never closes its server menu or releases the player's carried stack.
 */
final class NetworkHatchAmountScreen extends Screen {

    private static final ResourceLocation TEXTURE = ResourceLocation
            .fromNamespaceAndPath("ae2", "textures/guis/craft_amt.png");
    private static final Atlas TEXT_FIELD = new Atlas(
            ResourceLocation.fromNamespaceAndPath("ae2", "textures/guis/text_field.png"),
            128,
            128);
    private static final SlotGrid RESOURCE = new SlotGrid(23, 53, 1, 1);
    private static final int[] STEPS = { 1, 10, 100, 1000 };
    private static final int[] MODIFIED_STEPS = { 1, 16, 32, 64 };
    private final NetworkHatchMenu menu;
    private final int slot;
    private final UUID session;
    private final long revision;
    private final NetworkHatchResource resource;
    private final int initialAmount;
    private final Runnable returnToHatch;
    private final Button[] increases = new Button[4];
    private final Button[] decreases = new Button[4];
    private EditBox amount;
    private Button save;
    private Button back;
    private int left;
    private int top;

    NetworkHatchAmountScreen(NetworkHatchMenu menu, int slot, Runnable returnToHatch) {
        super(Component.translatable("menu.mmcece.network.amount"));
        this.menu = menu;
        this.slot = slot;
        this.returnToHatch = returnToHatch;
        var status = menu.status();
        session = status.session();
        revision = status.snapshot().configRevision();
        var row = status.snapshot().rows().get(slot);
        resource = row.configured();
        initialAmount = row.target();
    }

    @Override
    protected void init() {
        setDragging(false);
        left = (width - 176) / 2;
        top = (height - 107) / 2;
        String value = amount == null ? Integer.toString(initialAmount) : amount.getValue();
        amount = addRenderableWidget(IntegerFields.create(font, left + 50, top + 57, 62 - font.width("_"), 8, title));
        amount.setBordered(false);
        amount.setValue(value);
        setInitialFocus(amount);
        amount.setHighlightPos(0);
        int[] positions = { 20, 48, 82, 120 };
        int[] widths = { 22, 28, 32, 38 };
        for (int index = 0; index < 4; index++) {
            int step = index;
            increases[index] = addRenderableWidget(
                    NetworkHatchAmountWidgets
                            .button(left + positions[index], top + 30, widths[index], Component.empty(), () -> adjust(step, true)));
            decreases[index] = addRenderableWidget(
                    NetworkHatchAmountWidgets
                            .button(left + positions[index], top + 72, widths[index], Component.empty(), () -> adjust(step, false)));
        }
        save = addRenderableWidget(
                NetworkHatchAmountWidgets
                        .button(left + 120, top + 51, 38, Component.translatable("menu.mmcece.network.save"), this::submit));
        back = addRenderableWidget(NetworkHatchAmountWidgets.back(left + 152, top - 5, this::onClose));
        updateButtons();
    }

    private boolean current() {
        var status = menu.status();
        return minecraft.player != null && minecraft.player.containerMenu == menu && status != null && status.editable() && session.equals(status.session()) && revision == status.snapshot().configRevision() && status.snapshot().rows().get(slot).configured() != null;
    }

    Rect2i area() {
        return new Rect2i(left, top - 5, 176, 112);
    }

    @Override
    public void tick() {
        if (!current()) {
            onClose();
        }
    }

    private int parsedAmount() {
        return IntegerFields.read(amount).orElse(0);
    }

    private static int step(int index) {
        return hasShiftDown() || hasControlDown() ? MODIFIED_STEPS[index] : STEPS[index];
    }

    private void adjust(int index, boolean increase) {
        long value = Math.max(1, parsedAmount());
        value += increase ? step(index) : -step(index);
        amount.setValue(Long.toString(Math.clamp(value, 1L, Integer.MAX_VALUE)));
    }

    private void updateButtons() {
        boolean editable = current();
        int value = parsedAmount();
        amount.active = editable;
        amount.setEditable(editable);
        amount.setTextColor(value > 0 ? 0xF2F2F2 : 0xFF1900);
        save.active = editable && value > 0;
        for (int index = 0; index < 4; index++) {
            increases[index].setMessage(Component.literal("+" + step(index)));
            decreases[index].setMessage(Component.literal("-" + step(index)));
            increases[index].active = editable && value < Integer.MAX_VALUE;
            decreases[index].active = editable && value > 1;
        }
    }

    private void submit() {
        if (current() && parsedAmount() > 0) {
            menu.request(NetworkHatchPayloads.Operation.SET_AMOUNT, slot, parsedAmount());
            onClose();
        }
    }

    @Override
    public void onClose() {
        returnToHatch.run();
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            submit();
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // Screen.render calls this before its widgets. Match container screens and
        // never run the generic blur pass after drawing the quantity panel.
        renderTransparentBackground(graphics);
        GuiPanelDraw.at(graphics, left, top, 0, 176, 107, panel -> {
            panel.background(TEXTURE, 256, 256);
            // AE draws this separately from craft_amt.png around a borderless EditBox.
            int fieldV = !amount.active ? 12 : amount.isFocused() ? 24 : 0;
            TEXT_FIELD.draw(graphics, 48, 55, 0, fieldV, 1, 12);
            TEXT_FIELD.draw(graphics, 49, 55, 1, fieldV, 64, 12);
            TEXT_FIELD.draw(graphics, 113, 55, 127, fieldV, 1, 12);
            graphics.drawString(font, title, 8, 6, 0x404040, false);
            NetworkResourceDisplay.drawResource(graphics, font, resource, 1, RESOURCE.contentBounds(0), false);
        });
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        updateButtons();
        super.render(graphics, mouseX, mouseY, partialTick);
        if (amount.isMouseOver(mouseX, mouseY)) {
            graphics.renderTooltip(font, Component.translatable("menu.mmcece.network.range"), mouseX, mouseY);
        } else if (back.isMouseOver(mouseX, mouseY)) {
            graphics.renderTooltip(font, back.getMessage(), mouseX, mouseY);
        } else if (RESOURCE.contentAt(mouseX - left, mouseY - top, 1) == 0) {
            graphics.renderTooltip(font, NetworkResourceDisplay.resourceName(resource), mouseX, mouseY);
        }
    }
}
