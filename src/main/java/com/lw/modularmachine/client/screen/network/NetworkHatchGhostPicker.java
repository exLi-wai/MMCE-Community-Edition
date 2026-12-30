package com.lw.modularmachine.client.screen.network;

import com.lw.modularmachine.api.client.gui.DraggablePanel;
import com.lw.modularmachine.client.screen.SlotGrid;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.util.client.gui.ButtonPresets;
import com.lw.modularmachine.util.client.gui.GuiButtons;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;
import com.lw.modularmachine.util.client.gui.GuiTextures;
import com.lw.modularmachine.util.client.gui.PanelDragHandle;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.events.AbstractContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.UUID;

/** Client-side choice of one exact resource from a dragged ingredient. */
final class NetworkHatchGhostPicker extends AbstractContainerEventHandler implements DraggablePanel {

    private static final GuiTextures.NineSlice BACKGROUND = new GuiTextures.NineSlice(
            ResourceLocation.fromNamespaceAndPath("ae2", "textures/guis/background.png"),
            256,
            256,
            4);
    private static final int PADDING = 4;
    private static final int FOOTER = 16;
    private static final Component TITLE = Component.translatable("menu.mmcece.network.choose_resource");
    private final Font font = Minecraft.getInstance().font;
    private final NetworkHatchScreen parent;
    private final int slot;
    private final List<NetworkHatchResource> candidates;
    private final UUID session;
    private final long revision;
    private int left;
    private int top;
    private final PanelDragHandle handle = PanelDragHandle.topRight(this, PADDING, PADDING);
    private final SlotGrid grid;
    private final int panelWidth;
    private final int panelHeight;
    private final int lastPage;
    private final GuiButtons pageButtons = new GuiButtons(GuiButtons.Style.PAGE_ARROW);
    private int page;
    private int pressedButton = -1;
    private boolean dismissOnRelease;
    private @Nullable NetworkHatchResource pressedChoice;

    NetworkHatchGhostPicker(NetworkHatchScreen parent, int slot, List<NetworkHatchResource> candidates, UUID session, long revision) {
        this.parent = parent;
        this.slot = slot;
        this.candidates = List.copyOf(candidates);
        this.session = session;
        this.revision = revision;
        var anchor = parent.ghostArea(slot);
        int minX = Math.max(0, parent.getGuiLeft());
        int maxX = Math.min(parent.width, parent.getGuiLeft() + parent.getXSize());
        int minY = Math.max(0, parent.getGuiTop());
        int maxY = Math.min(parent.height, parent.getGuiTop() + parent.getYSize());
        int below = anchor.getY() + anchor.getHeight() + 1;
        int above = anchor.getY() - 1;
        int room = Math.max(maxY - below, above - minY);
        int header = headerHeight();
        int columns = Math.clamp(candidates.size(), 1, Math.max(1, SlotGrid.fitting(maxX - minX - 2 * PADDING)));
        int totalRows = SlotGrid.forCount(columns, candidates.size()).rows();
        int gridRoom = room - header - PADDING;
        int availableRows = Math.max(1, SlotGrid.fitting(gridRoom));
        boolean paged = totalRows > availableRows;
        int rows = paged ? Math.max(1, SlotGrid.fitting(gridRoom - FOOTER)) : totalRows;
        grid = SlotGrid.fromFrame(PADDING, header, columns, rows);
        lastPage = Math.ceilDiv(candidates.size(), grid.capacity()) - 1;
        int titleWidth = PADDING + font.width(TITLE) + handle.reservedWidth();
        panelWidth = Math.min(maxX - minX, Math.max(grid.width() + 2 * PADDING, titleWidth));
        panelHeight = header + grid.height() + PADDING + (paged ? FOOTER : 0);
        if (paged) {
            int y = panelHeight - PADDING - FOOTER;
            pageButtons.addButton(
                    panelWidth - PADDING - FOOTER,
                    y,
                    0,
                    FOOTER,
                    FOOTER,
                    ButtonPresets.NEXT,
                    () -> page < lastPage,
                    () -> page++);
            pageButtons.addButton(PADDING, y, 0, FOOTER, FOOTER, ButtonPresets.PREVIOUS, () -> page > 0, () -> page--);
        }
        left = Math.clamp(anchor.getX() - PADDING - 1, minX, Math.max(minX, maxX - panelWidth));
        top = Math
                .clamp(maxY - below >= panelHeight ? below : above - panelHeight, minY, Math.max(minY, maxY - panelHeight));
    }

    @Override
    public ScreenRectangle bounds() {
        return new ScreenRectangle(left, top, panelWidth, panelHeight);
    }

    @Override
    public void setPosition(int left, int top) {
        this.left = left;
        this.top = top;
    }

    private int headerHeight() {
        return Math.max(handle.reservedHeight(), font.lineHeight + 2 * PADDING);
    }

    void render(GuiGraphics graphics, int mouseX, int mouseY) {
        var visible = grid.page(page, candidates.size());
        int hoveredCell = grid.frameAt(mouseX - left, mouseY - top, visible.size());
        var hovered = hoveredCell < 0 ? null : candidates.get(visible.index(hoveredCell));
        GuiPanelDraw.at(graphics, 0, 0, 350, parent.width, parent.height, overlay -> {
            GuiPanelDraw.at(
                    graphics,
                    left,
                    top,
                    0,
                    panelWidth,
                    panelHeight,
                    panel -> drawChoices(graphics, mouseX - left, mouseY - top, visible, hoveredCell));
            if (hovered instanceof NetworkHatchResource.Item item) {
                graphics.renderTooltip(font, item.stack(), mouseX, mouseY);
            } else if (hovered != null) {
                graphics.renderTooltip(font, NetworkResourceDisplay.resourceName(hovered), mouseX, mouseY);
            }
            handle.render(graphics, mouseX, mouseY, 0);
        });
    }

    private void drawChoices(GuiGraphics graphics, int mouseX, int mouseY, SlotGrid.Range visible, int hoveredCell) {
        int header = headerHeight();
        GuiTextures.blitNineSlice(graphics, BACKGROUND, 0, 0, panelWidth, panelHeight);
        GuiPanelDraw.trimmedText(
                graphics,
                font,
                TITLE,
                PADDING,
                (header - font.lineHeight) / 2,
                Math.max(0, panelWidth - PADDING - handle.reservedWidth()),
                0xFF404040);
        for (int cell = 0; cell < visible.size(); cell++) {
            NetworkHatchAmountWidgets.AE_SLOT.draw(graphics, grid.frameBounds(cell));
            NetworkResourceDisplay.drawResource(graphics, font, candidates.get(visible.index(cell)), 1, grid.contentBounds(cell), false);
        }
        if (hoveredCell >= 0) {
            var cell = grid.contentBounds(hoveredCell);
            graphics.fill(cell.left(), cell.top(), cell.right(), cell.bottom(), 200, 0x80FFFFFF);
        }
        if (lastPage > 0) {
            int y = panelHeight - PADDING - FOOTER;
            pageButtons.draw(graphics, font, 0, 0, mouseX, mouseY);
            String label = (page + 1) + "/" + (lastPage + 1);
            if (font.width(label) <= panelWidth - 2 * (PADDING + FOOTER)) {
                graphics.drawString(font, label, (panelWidth - font.width(label)) / 2, y + 4, 0xFF404040, false);
            }
        }
    }

    @Nullable
    private NetworkHatchResource choiceAt(double x, double y) {
        var visible = grid.page(page, candidates.size());
        int index = visible.index(grid.frameAt(x - left, y - top, visible.size()));

        return index < 0 ? null : candidates.get(index);
    }

    boolean contains(double x, double y) {
        return x >= left && x < left + panelWidth && y >= top && y < top + panelHeight;
    }

    @Override
    public List<? extends GuiEventListener> children() {
        return List.of(handle);
    }

    void cancelInput() {
        handle.cancelDrag();
        setDragging(false);
        setFocused(null);
        pressedButton = -1;
        pressedChoice = null;
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            parent.closeGhostPicker();
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (!handle.isHeld() && contains(x, y) && vertical != 0) {
            page = Math.clamp(page - (int) Math.signum(vertical), 0, lastPage);
            pressedChoice = null;
        }
        return true;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (pressedButton != -1) {
            return true;
        }
        pressedButton = button;
        dismissOnRelease = !contains(x, y);
        if (super.mouseClicked(x, y, button)) {
            return true;
        }
        pressedChoice = button == 0 && !dismissOnRelease && !pageButtons.click(left, top, x, y) ? choiceAt(x, y) : null;
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (button == pressedButton) {
            var choice = pressedChoice;
            pressedButton = -1;
            pressedChoice = null;
            if (isDragging()) {
                super.mouseReleased(x, y, button);
                return true;
            }
            if (dismissOnRelease || !current()) {
                parent.closeGhostPicker();
            } else if (choice != null && choice == choiceAt(x, y)) {
                parent.closeGhostPicker();
                parent.acceptGhost(slot, choice, session, revision);
            }
        }
        return true;
    }

    boolean current() {
        return parent.isGhostEditCurrent(session, revision);
    }
}
