package com.lw.modularmachine.client.screen.port;

import com.lw.modularmachine.api.client.gui.DraggablePanel;
import com.lw.modularmachine.item.tool.WrenchInteractions;
import com.lw.modularmachine.menu.port.PortAutoIoMenu;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;
import com.lw.modularmachine.util.client.gui.GuiTextures;
import com.lw.modularmachine.util.client.gui.PanelDragHandle;

import net.minecraft.client.gui.ComponentPath;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.navigation.FocusNavigationEvent;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.fluids.FluidStack;

import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;
import java.util.List;
import java.util.function.Consumer;

/**
 * A child of the container screen; all six buttons address absolute world
 * faces.
 */
final class PortAutoIoPanel extends Screen implements DraggablePanel {

    static final ResourceLocation PLATE = ResourceLocation.fromNamespaceAndPath("mmcece", "textures/gui/button_2.png");
    private static final GuiTextures.NineSlice BACKGROUND = new GuiTextures.NineSlice(PLATE, 20, 22, 4);
    private static final int WIDTH = 112, HEIGHT = 100, CELL = 22;
    private static final String PREFIX = "gui.mmcece.port_auto_io.";
    private final EnumMap<Direction, FaceButton> faces = new EnumMap<>(Direction.class);
    private final @Nullable Level level;
    private final BlockPos origin;
    private final PortAutoIoEdits edits;
    private final Consumer<Direction> toggle;
    private final Runnable close;
    private PanelDragHandle handle;
    private int left, top;
    private boolean narrationScheduled;

    PortAutoIoPanel(Component title, @Nullable Level level, BlockPos origin, PortAutoIoEdits edits, Consumer<Direction> toggle, Runnable close, int anchorX, int anchorY) {
        super(title);
        this.level = level;
        this.origin = origin;
        this.edits = edits;
        this.toggle = toggle;
        this.close = close;
        left = anchorX - 20 >= WIDTH ? anchorX - 20 - WIDTH : anchorX;
        top = anchorY;
    }

    static Component title(PortAutoIoMenu menu) {
        return Component.translatable(PREFIX + (menu.port().resources().kind().isInput() ? "input" : "output"));
    }

    @Override
    protected void init() {
        faces.clear();
        handle = addRenderableWidget(PanelDragHandle.topRight(this, 4, 4));
        face(Direction.UP, 1, 0);
        face(Direction.WEST, 0, 1);
        face(Direction.NORTH, 1, 1);
        face(Direction.EAST, 2, 1);
        face(Direction.DOWN, 1, 2);
        face(Direction.SOUTH, 2, 2);
        tick();
        setPosition(Math.clamp(left, 0, Math.max(0, width - WIDTH)), Math.clamp(top, 0, Math.max(0, height - HEIGHT)));
        setInitialFocus(faces.get(Direction.UP));
    }

    private void face(Direction direction, int column, int row) {
        faces.put(direction, addRenderableWidget(new FaceButton(direction, column, row)));
    }

    @Override
    public ScreenRectangle bounds() {
        return new ScreenRectangle(left, top, WIDTH, HEIGHT);
    }

    @Override
    public void setPosition(int x, int y) {
        left = x;
        top = y;
        for (var face : faces.values()) {
            face.setPosition(x + (WIDTH - CELL * 3) / 2 + face.column * CELL, y + 27 + face.row * CELL);
        }
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        GuiTextures.blitNineSlice(graphics, BACKGROUND, left, top, WIDTH, HEIGHT);
        GuiPanelDraw.trimmedText(graphics, font, title, left + 7, top + 8, WIDTH - handle.reservedWidth() - 8, 0xFF404040);
        if (!edits.canSend()) {
            graphics.drawString(font, editStatus(), left + 7, top + 18, 0xFF545454, false);
        }
    }

    private Component editStatus() {
        String key = !edits.editable() ? "read_only" : edits.canSend() ? "editable" : "waiting";
        return Component.translatable(PREFIX + key);
    }

    void syncKeyboardEdits(int mask, int acknowledgement, boolean mayEdit, Runnable scheduleNarration) {
        var face = getFocused() instanceof FaceButton button ? button : null;
        boolean enabled = face != null && edits.enabled(face.direction);
        boolean editable = edits.editable();
        edits.synchronize(mask, acknowledgement, mayEdit);
        if (!narrationScheduled && face != null && (enabled != edits.enabled(face.direction) || editable != edits.editable())) {
            narrationScheduled = true;
            scheduleNarration.run();
        }
    }

    void narrate(NarrationElementOutput output, boolean keyboard) {
        narrationScheduled = false;
        if (keyboard && getFocused() instanceof NarratableEntry focused) {
            output.add(NarratedElementType.TITLE, getNarrationMessage());
            output.add(NarratedElementType.USAGE, getUsageNarration());
            focused.updateNarration(output.nest());
        } else {
            super.updateNarrationState(output);
        }
        if (!edits.canSend() || (keyboard && getFocused() instanceof FaceButton)) {
            output.add(NarratedElementType.HINT, editStatus());
        }
    }

    @Override
    public void triggerImmediateNarration(boolean onlyNarrateNew) {
        // The host screen owns the collector and schedules narration for this modal,
        // including on open.
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        for (var face : faces.values()) {
            boolean keyboard = minecraft.getLastInputType().isKeyboard();
            if (keyboard ? face.isFocused() : face.isHovered()) {
                int hintX = keyboard ? face.getX() + face.getWidth() : mouseX;
                int hintY = keyboard ? face.getY() : mouseY;
                graphics.renderComponentTooltip(font, List.of(face.getMessage(), face.neighborName()), hintX, hintY);
                break;
            }
        }
    }

    @Override
    public void tick() {
        for (var face : faces.values()) {
            face.refresh();
        }
    }

    @Override
    public void onClose() {
        close.run();
    }

    private final class FaceButton extends Button {

        private final Direction direction;
        private final int column, row;
        private final BlockPos pos;
        private @Nullable BlockState neighbor;
        private @Nullable ItemStack item;
        private @Nullable FluidStack fluid;

        FaceButton(Direction direction, int column, int row) {
            super(0, 0, CELL - 1, CELL - 1, WrenchInteractions.direction(direction), button -> toggle.accept(direction),
                    DEFAULT_NARRATION);
            this.direction = direction;
            this.column = column;
            this.row = row;
            pos = origin.relative(direction);
        }

        private void refresh() {
            BlockState state = level != null && level.hasChunkAt(pos) ? level.getBlockState(pos) : null;
            if (state != neighbor) {
                neighbor = state;
                item = state == null || state.isAir() ? null : state.getBlock().asItem().getDefaultInstance();
                fluid = item != null && item.isEmpty() && !state.getFluidState().isEmpty() ? new FluidStack(state.getFluidState().getType(), 1000) : null;
            }
        }

        private Component neighborName() {
            if (neighbor == null) {
                return Component.translatable(PREFIX + "unloaded");
            }
            if (neighbor.isAir()) {
                return Component.translatable(PREFIX + "empty");
            }
            var block = neighbor.getBlock();
            return item != null && item.isEmpty() ? Component.translatable(PREFIX + "no_item", block.getName()) : block
                    .getName();
        }

        @Override
        public Component getMessage() {
            return Component.translatable(
                    PREFIX + (edits.enabled(direction) ? "enabled" : "disabled"),
                    WrenchInteractions.direction(direction));
        }

        @Override
        public @Nullable ComponentPath nextFocusPath(FocusNavigationEvent event) {
            // Read-only faces remain keyboard-inspectable; active still gates activation.
            return visible && !isFocused() ? ComponentPath.leaf(this) : null;
        }

        @Override
        public void updateWidgetNarration(NarrationElementOutput output) {
            active = edits.canSend();
            super.updateWidgetNarration(output);
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            boolean enabled = edits.enabled(direction);
            active = edits.canSend();
            int x = getX(), y = getY();
            graphics.fill(x, y, x + getWidth(), y + getHeight(), enabled ? 0xFF428252 : 0xFF686868);
            graphics.fill(x + 2, y + 2, x + getWidth() - 2, y + getHeight() - 2, enabled ? 0xFFA6CBAA : 0xFF969696);
            if (neighbor == null) {
                graphics.drawCenteredString(font, "?", x + getWidth() / 2, y + 6, 0xFFFFE4A8);
            } else if (item != null && !item.isEmpty()) {
                graphics.renderItem(item, x + 2, y + 2);
            } else if (fluid != null) {
                GuiTextures.fluidSprite(graphics, fluid, x + 2, y + 2, 16, 16);
            } else if (!neighbor.isAir()) {
                var sprite = minecraft.getBlockRenderer().getBlockModel(neighbor).getParticleIcon(ModelData.EMPTY);
                graphics.blit(x + 2, y + 2, 0, 16, 16, sprite);
            }
            var pose = graphics.pose();
            pose.pushPose();
            try {
                pose.translate(0, 0, 200);
                graphics.fill(x + 13, y + 13, x + 21, y + 21, enabled ? 0xFF166530 : 0xFF5A4242);
                graphics.fill(x + 15, y + 16, x + 20, y + 17, 0xFFFFFFFF);
                if (enabled) {
                    graphics.fill(x + 17, y + 14, x + 18, y + 19, 0xFFFFFFFF);
                }
                if (isHoveredOrFocused()) {
                    graphics.renderOutline(x, y, getWidth(), getHeight(), 0xFFFFFFFF);
                }
            } finally {
                pose.popPose();
            }
        }
    }
}
