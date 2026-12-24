package com.lw.modularmachine.client.screen.network;

import com.lw.modularmachine.client.screen.SlotGrid;
import com.lw.modularmachine.menu.network.PatternProviderMenu;
import com.lw.modularmachine.network.port.PatternProviderPayloads;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Legacy provider layout with a paged cache view and an optional pattern slot
 * filter.
 */
public final class PatternProviderScreen extends AbstractContainerScreen<PatternProviderMenu> {

    private static final GuiTextures.Atlas ATLAS = new GuiTextures.Atlas(
            ResourceLocation.fromNamespaceAndPath("mmcece", "textures/gui/mepatternprovider.png"),
            256,
            256);
    private static final SlotGrid PATTERN_SLOTS = new SlotGrid(8, 28, 9, 4);
    private static final SlotGrid CACHE_SLOTS = new SlotGrid(181, 28, 3, 7);
    private boolean draggingScroll;

    public PatternProviderScreen(PatternProviderMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 256;
        imageHeight = 196;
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
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        GuiPanelDraw.at(graphics, leftPos, topPos, 0, imageWidth, imageHeight, panel -> {
            ATLAS.draw(graphics, 0, 0, 0, 0, imageWidth, imageHeight);
            for (int index = 0; index < 36; index++) {
                var slot = menu.getSlot(index);
                NetworkPortAmountWidgets.patternSlotBackground(graphics, slot.x, slot.y);
            }
            ATLAS.draw(graphics, 215, 7, inside(mouseX, mouseY, 215, 7, 16, 16) ? 194 : 176, 214, 16, 16);
            ATLAS.draw(graphics, 240, 157, inside(mouseX, mouseY, 240, 157, 9, 11) ? 241 : 230, 214, 9, 11);
            var status = menu.status();
            if (status == null) {
                return;
            }
            var snapshot = status.snapshot();
            var entries = snapshot.entries();
            for (int index = 0; index < entries.size(); index++) {
                var entry = entries.get(index);
                var cell = CACHE_SLOTS.cellBounds(index);
                ATLAS.draw(graphics, cell.left() - 1, cell.top() - 1, 220, 232, 18, 18);
                NetworkResourceDisplay
                        .drawResource(graphics, font, entry.resource(), entry.amount(), cell.left(), cell.top(), true);
            }
            int maxRow = Math.max(0, snapshot.totalRows() - CACHE_SLOTS.rows());
            int thumbY = maxRow == 0 ? 0 : (int) ((long) snapshot.firstRow() * 106 / maxRow);
            int thumbU = maxRow == 0 ? 209 : draggingScroll ? 198 : inside(mouseX, mouseY, 240, 28, 9, 124) ? 187 : 176;
            ATLAS.draw(graphics, 240, 28 + thumbY, thumbU, 232, 9, 18);
            NetworkResourceDisplay.drawResource(graphics, font, snapshot.fluid(), snapshot.fluidAmount(), 232, 172, true);
        });
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawString(font, title, 7, 11, 0x404040, false);
        graphics.drawString(font, Component.translatable("menu.mmcece.pattern.cached"), 180, 11, 0x404040, false);
        graphics.drawString(font, playerInventoryTitle, 7, 101, 0x404040, false);
        graphics.drawString(font, Component.translatable("menu.mmcece.pattern.independent"), 180, 158, 0x404040, false);
        int entry = cacheEntryAt(mouseX, mouseY);
        if (entry >= 0) {
            var cell = CACHE_SLOTS.cellBounds(entry);
            renderSlotHighlight(graphics, cell.left(), cell.top(), 0);
        } else if (inside(mouseX, mouseY, 232, 172, 16, 16)) {
            renderSlotHighlight(graphics, 232, 172, 0);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        var tooltip = new ArrayList<Component>();
        if (inside(mouseX, mouseY, 215, 7, 16, 16)) {
            tooltip.add(Component.translatable("menu.mmcece.pattern.return"));
            tooltip.add(Component.translatable("menu.mmcece.pattern.return.description"));
        } else if (inside(mouseX, mouseY, 240, 157, 9, 11)) {
            tooltip.add(Component.translatable("menu.mmcece.pattern.independent.description"));
        } else if (menu.status() != null) {
            var snapshot = menu.status().snapshot();
            int entry = cacheEntryAt(mouseX, mouseY);
            int pattern = PATTERN_SLOTS.indexAt(mouseX - leftPos, mouseY - topPos);
            if (entry >= 0) {
                var value = snapshot.entries().get(entry);
                tooltip.add(NetworkResourceDisplay.resourceName(value.resource()));
                tooltip.add(Component.translatable("menu.mmcece.pattern.amount", value.amount()));
                tooltip.add(Component.translatable("menu.mmcece.pattern.slot", value.slot() + 1));
                if (value.retired()) {
                    tooltip.add(Component.translatable("menu.mmcece.pattern.retired"));
                }
            } else if (inside(mouseX, mouseY, 232, 172, 16, 16)) {
                if (snapshot.fluid() != null) {
                    tooltip.add(NetworkResourceDisplay.resourceName(snapshot.fluid()));
                }
                tooltip
                        .add(Component.translatable("menu.mmcece.pattern.fluid", snapshot.fluidAmount(), snapshot.fluidCapacity()));
                tooltip.add(Component.translatable("menu.mmcece.pattern.fluid.description"));
            } else if (pattern >= 0 && menu.getCarried().isEmpty() && !menu.getSlot(pattern).hasItem()) {
                tooltip.add(patternFilterHint(pattern));
            }
        }
        if (!tooltip.isEmpty()) {
            graphics.renderComponentTooltip(font, tooltip, mouseX, mouseY);
        } else {
            renderTooltip(graphics, mouseX, mouseY);
        }
    }

    @Override
    protected List<Component> getTooltipFromContainerItem(ItemStack stack) {
        var tooltip = new ArrayList<>(super.getTooltipFromContainerItem(stack));
        if (hoveredSlot != null && hoveredSlot.index < 36) {
            tooltip.add(Component.empty());
            tooltip.add(patternFilterHint(hoveredSlot.index).withStyle(ChatFormatting.GRAY));
        }
        return tooltip;
    }

    private MutableComponent patternFilterHint(int slot) {
        boolean selected = menu.status() != null && menu.status().snapshot().selectedSlot() == slot;
        return Component.translatable(selected ? "menu.mmcece.pattern.select_all" : "menu.mmcece.pattern.select");
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        var status = menu.status();
        if (status != null) {
            int slot = status.snapshot().selectedSlot();
            if (button == 0 && inside(mouseX, mouseY, 215, 7, 16, 16)) {
                menu.request(PatternProviderPayloads.Operation.RETURN_ALL, slot, 0);
                return true;
            }
            if ((button == 0 || button == 1) && inside(mouseX, mouseY, 232, 172, 16, 16)) {
                menu.request(PatternProviderPayloads.Operation.FLUID_CONTAINER, slot, 0);
                return true;
            }
            if (button == 0 && inside(mouseX, mouseY, 240, 28, 9, 124)) {
                draggingScroll = true;
                scrollTo(mouseY);
                return true;
            }
            int selected = PATTERN_SLOTS.indexAt(mouseX - leftPos, mouseY - topPos);
            if (button == 0 && selected >= 0 && menu.getCarried().isEmpty() && !hasShiftDown()) {
                int filter = selected == slot ? PatternProviderPayloads.ALL_SLOTS : selected;
                menu.request(PatternProviderPayloads.Operation.SELECT_SLOT, filter, 0);
                return true;
            }
        }

        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        if (menu.status() != null && inside(x, y, 180, 27, 69, 126)) {
            var snapshot = menu.status().snapshot();
            int row = Math.clamp(
                    (long) snapshot.firstRow() - (int) Math.signum(scrollY),
                    0,
                    Math.max(0, snapshot.totalRows() - CACHE_SLOTS.rows()));
            menu.request(PatternProviderPayloads.Operation.SCROLL, snapshot.selectedSlot(), row);
            return true;
        }

        return super.mouseScrolled(x, y, scrollX, scrollY);
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (draggingScroll && button == 0) {
            scrollTo(y);
            return true;
        }

        return super.mouseDragged(x, y, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (draggingScroll && button == 0) {
            draggingScroll = false;
            return true;
        }

        return super.mouseReleased(x, y, button);
    }

    private void scrollTo(double y) {
        if (menu.status() != null) {
            var snapshot = menu.status().snapshot();
            int maxRow = Math.max(0, snapshot.totalRows() - CACHE_SLOTS.rows());
            int row = (int) Math.round(Math.clamp((y - topPos - 37) / 106, 0, 1) * maxRow);
            menu.request(PatternProviderPayloads.Operation.SCROLL, snapshot.selectedSlot(), row);
        }
    }

    private boolean inside(double x, double y, int left, int top, int width, int height) {
        return x >= leftPos + left && x < leftPos + left + width && y >= topPos + top && y < topPos + top + height;
    }

    private int cacheEntryAt(int x, int y) {
        int entry = CACHE_SLOTS.indexAt(x - leftPos, y - topPos);
        var status = menu.status();
        return status != null && entry < status.snapshot().entries().size() ? entry : -1;
    }
}
