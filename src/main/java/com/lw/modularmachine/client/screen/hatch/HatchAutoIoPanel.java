package com.lw.modularmachine.client.screen.hatch;

import com.lw.modularmachine.api.client.gui.DraggablePanel;
import com.lw.modularmachine.item.tool.WrenchInteractions;
import com.lw.modularmachine.machine.component.HatchChannelSpec;
import com.lw.modularmachine.menu.hatch.HatchAutoIoMenu;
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

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * A child of the container screen; all six buttons address absolute world
 * faces.
 */
final class HatchAutoIoPanel extends Screen implements DraggablePanel {

    static final ResourceLocation PLATE = ResourceLocation.fromNamespaceAndPath("mmcece", "textures/gui/button_2.png");
    private static final GuiTextures.NineSlice BACKGROUND = new GuiTextures.NineSlice(PLATE, 20, 22, 4);
    private static final int CELL = 22, GRID_HEIGHT = CELL * 3 + 7;
    private static final int PAGE_SIZE = 3, TAB_Y = 25, TAB_HEIGHT = 16, ARROW_SPACE = 17;
    private static final String PREFIX = "gui.mmcece.port_auto_io.";
    private final EnumMap<Direction, FaceButton> faces = new EnumMap<>(Direction.class);
    private final @Nullable Level level;
    private final BlockPos origin;
    private final HatchAutoIoEdits edits;
    private final Consumer<Direction> toggle;
    private final Runnable close;
    private final List<HatchChannelSpec> channels;
    private final Runnable syncEdits;
    private final int panelWidth, panelHeight;
    private final List<PanelButton> controls = new ArrayList<>();
    private PanelDragHandle handle;
    private int selected;
    private int left, top;
    private boolean narrationScheduled;

    HatchAutoIoPanel(Component title, @Nullable Level level, BlockPos origin, HatchAutoIoEdits edits, Consumer<Direction> toggle, Runnable close, List<HatchChannelSpec> channels, Runnable syncEdits, int anchorX, int anchorY) {
        super(title);
        this.channels = channels;
        this.syncEdits = syncEdits;
        panelWidth = 112 + (channels.size() > PAGE_SIZE ? 2 * ARROW_SPACE : 0);
        panelHeight = 100 + (channels.size() > 1 ? TAB_HEIGHT + 4 : 0);
        this.level = level;
        this.origin = origin;
        this.edits = edits;
        this.toggle = toggle;
        this.close = close;
        left = anchorX - 20 >= panelWidth ? anchorX - 20 - panelWidth : anchorX;
        top = anchorY;
    }

    static Component title(HatchAutoIoMenu menu) {
        return directionTitle(menu.inputHatch());
    }

    private static Component directionTitle(boolean input) {
        return Component.translatable(PREFIX + (input ? "input" : "output"));
    }

    @Override
    public Component getTitle() {
        if (channels.isEmpty()) {
            return super.getTitle();
        }

        return directionTitle(channels.get(selected).spec().kind().isInput());
    }

    @Override
    protected void init() {
        faces.clear();
        controls.clear();
        handle = addRenderableWidget(PanelDragHandle.topRight(this, 4, 4));
        if (channels.size() > 1) {
            addChannelControls();
        }
        face(Direction.UP, 1, 0);
        face(Direction.WEST, 0, 1);
        face(Direction.NORTH, 1, 1);
        face(Direction.EAST, 2, 1);
        face(Direction.DOWN, 1, 2);
        face(Direction.SOUTH, 2, 2);
        updatePermissions();
        tick();
        setPosition(Math.clamp(left, 0, Math.max(0, width - panelWidth)), Math.clamp(top, 0, Math.max(0, height - panelHeight)));
        setInitialFocus(faces.get(Direction.UP));
    }

    String selectedChannel() {
        return channels.get(selected).id();
    }

    void updatePermissions() {
        boolean editable = edits.canSend();
        for (var face : faces.values()) {
            face.active = editable;
        }
    }

    private void addChannelControls() {
        boolean paged = channels.size() > PAGE_SIZE;
        int edge = 6 + (paged ? ARROW_SPACE : 0);
        int span = (panelWidth - edge * 2 + 2) / Math.min(channels.size(), PAGE_SIZE);
        if (paged) {
            control(5, TAB_Y, 16, Component.literal("<"), Component.translatable(PREFIX + "previous"), -1, () -> page(-1));
        }
        var counts = channels.stream().collect(Collectors.groupingBy(channel -> channel.spec().resource(), Collectors.counting()));
        for (int i = 0; i < channels.size(); i++) {
            int index = i;
            var channel = channels.get(index);
            var resource = channel.spec().resource();
            var name = Component.translatable(PREFIX + resource.id().getPath());
            boolean repeated = counts.get(resource) > 1;
            var label = repeated ? Component.literal((index + 1) + " " + channel.id()) : name;
            var mode = directionTitle(channel.spec().kind().isInput());
            var detail = Component.translatable(PREFIX + "channel", name, mode, channel.id());
            control(edge + index % PAGE_SIZE * span, TAB_Y, span - 2, label, detail, index, () -> select(index));
        }
        if (paged) {
            control(panelWidth - 21, TAB_Y, 16, Component.literal(">"), Component.translatable(PREFIX + "next"), -1, () -> page(1));
        }
        updatePage();
    }

    private void control(int x, int y, int width, Component label, Component detail, int channel, Runnable action) {
        controls.add(addRenderableWidget(new PanelButton(x, y, width, label, detail, channel, action)));
    }

    private void page(int delta) {
        int pages = Math.ceilDiv(channels.size(), PAGE_SIZE);
        select(Math.floorMod(selected / PAGE_SIZE + delta, pages) * PAGE_SIZE);
    }

    private void select(int index) {
        selected = index;
        updatePage();
        syncEdits.run();
    }

    private void updatePage() {
        for (var button : controls) {
            button.visible = button.channel < 0 || button.channel / PAGE_SIZE == selected / PAGE_SIZE;
        }
    }

    @Override
    public Component getNarrationMessage() {
        for (var button : controls) {
            if (button.channel == selected) {
                return button.getMessage();
            }
        }
        return getTitle();
    }

    private void face(Direction direction, int column, int row) {
        faces.put(direction, addRenderableWidget(new FaceButton(direction, column, row)));
    }

    @Override
    public ScreenRectangle bounds() {
        return new ScreenRectangle(left, top, panelWidth, panelHeight);
    }

    @Override
    public void setPosition(int x, int y) {
        left = x;
        top = y;
        for (var button : controls) {
            button.setPosition(x + button.offsetX, y + button.offsetY);
        }
        for (var face : faces.values()) {
            face.setPosition(x + (panelWidth - CELL * 3) / 2 + face.column * CELL, y + panelHeight - GRID_HEIGHT + face.row * CELL);
        }
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        GuiTextures.blitNineSlice(graphics, BACKGROUND, left, top, panelWidth, panelHeight);
        GuiPanelDraw.trimmedText(graphics, font, getTitle(), left + 7, top + 8, panelWidth - handle.reservedWidth() - 8, 0xFF404040);
    }

    private Component editStatus() {
        if (!edits.editable()) {
            return Component.translatable(PREFIX + "read_only");
        }

        return Component.translatable(PREFIX + (edits.canSend() ? "editable" : "waiting"));
    }

    void syncKeyboardEdits(Runnable sync, Runnable scheduleNarration) {
        var face = getFocused() instanceof FaceButton button ? button : null;
        boolean enabled = face != null && edits.enabled(face.direction);
        boolean editable = edits.editable();
        sync.run();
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
        boolean keyboard = minecraft.getLastInputType().isKeyboard();
        int hintX = mouseX;
        int hintY = mouseY;
        for (var button : controls) {
            if (!button.visible) {
                continue;
            }
            if (keyboard) {
                if (!button.isFocused()) {
                    continue;
                }
                hintX = button.getX() + button.getWidth();
                hintY = button.getY();
            } else if (!button.isHovered()) {
                continue;
            }
            graphics.renderTooltip(font, font.split(button.getMessage(), Math.min(240, width - 16)), hintX, hintY);
            return;
        }
        for (var face : faces.values()) {
            if (keyboard) {
                if (!face.isFocused()) {
                    continue;
                }
                hintX = face.getX() + face.getWidth();
                hintY = face.getY();
            } else if (!face.isHovered()) {
                continue;
            }
            List<Component> lines;
            if (edits.canSend()) {
                lines = List.of(face.getMessage(), face.neighborName());
            } else {
                lines = List.of(face.getMessage(), face.neighborName(), editStatus());
            }
            graphics.renderComponentTooltip(font, lines, hintX, hintY);
            break;
        }
    }

    @Override
    public void tick() {
        for (var face : faces.values()) {
            face.refresh();
        }
    }

    void cancelInput() {
        handle.cancelDrag();
        setDragging(false);
        setFocused(null);
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (button == 0 && !bounds().containsPoint((int) Math.floor(x), (int) Math.floor(y))) {
            onClose();
            return true;
        }
        syncEdits.run();
        return super.mouseClicked(x, y, button);
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        syncEdits.run();
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public void onClose() {
        close.run();
    }

    private final class PanelButton extends Button {

        private final int offsetX, offsetY, channel;
        private final Component label;

        PanelButton(int x, int y, int width, Component label, Component detail, int channel, Runnable action) {
            super(x, y, width, TAB_HEIGHT, detail, button -> action.run(), DEFAULT_NARRATION);
            this.offsetX = x;
            this.offsetY = y;
            this.label = label;
            this.channel = channel;
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            int x = getX(), y = getY();
            boolean chosen = channel == selected;
            if (chosen) {
                graphics.fill(x, y, x + getWidth(), y + getHeight(), 0xFF428252);
                graphics.fill(x + 1, y + 1, x + getWidth() - 1, y + getHeight() - 1, 0xFFA6CBAA);
            } else {
                GuiTextures.blitNineSlice(graphics, BACKGROUND, x, y, getWidth(), getHeight());
            }
            int available = getWidth() - 4;
            String text = label.getString();
            if (font.width(text) > available) {
                text = font.plainSubstrByWidth(text, available - font.width("…")) + "…";
            }
            int textColor = chosen ? 0xFF164A28 : 0xFF404040;
            graphics.drawString(font, text, x + (getWidth() - font.width(text)) / 2, y + 4, textColor, false);
            if (isHoveredOrFocused()) {
                graphics.renderOutline(x, y, getWidth(), getHeight(), 0xFF205A70);
            }
        }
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
            BlockState state = null;
            if (level != null && level.hasChunkAt(pos)) {
                state = level.getBlockState(pos);
            }
            if (state != neighbor) {
                neighbor = state;
                if (state == null || state.isAir()) {
                    item = null;
                } else {
                    item = state.getBlock().asItem().getDefaultInstance();
                }
                if (item != null && item.isEmpty() && !state.getFluidState().isEmpty()) {
                    fluid = new FluidStack(state.getFluidState().getType(), 1000);
                } else {
                    fluid = null;
                }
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
            if (item != null && item.isEmpty()) {
                return Component.translatable(PREFIX + "no_item", block.getName());
            }

            return block.getName();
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
            if (visible && !isFocused()) {
                return ComponentPath.leaf(this);
            }

            return null;
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            boolean enabled = edits.enabled(direction);
            int x = getX(), y = getY();
            int border, background, indicator;
            if (enabled) {
                border = 0xFF428252;
                background = 0xFFA6CBAA;
                indicator = 0xFF166530;
            } else {
                border = 0xFF686868;
                background = 0xFF969696;
                indicator = 0xFF5A4242;
            }
            graphics.fill(x, y, x + getWidth(), y + getHeight(), border);
            graphics.fill(x + 2, y + 2, x + getWidth() - 2, y + getHeight() - 2, background);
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
                graphics.fill(x + 13, y + 13, x + 21, y + 21, indicator);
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
