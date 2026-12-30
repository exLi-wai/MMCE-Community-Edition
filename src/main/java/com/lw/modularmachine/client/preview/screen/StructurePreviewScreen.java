package com.lw.modularmachine.client.preview.screen;

import com.lw.modularmachine.api.client.preview.PreviewCamera;
import com.lw.modularmachine.api.client.preview.PreviewRenderer;
import com.lw.modularmachine.api.client.preview.PreviewSceneData;
import com.lw.modularmachine.api.client.preview.PreviewViewport;
import com.lw.modularmachine.client.controller.ViewerModelPreview;
import com.lw.modularmachine.client.preview.model.ClientMachineCatalog;
import com.lw.modularmachine.client.preview.model.MachinePreviewDefinition;
import com.lw.modularmachine.util.client.gui.ButtonPresets;
import com.lw.modularmachine.util.client.gui.GuiButtons;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static com.lw.modularmachine.util.client.gui.GuiPanelDraw.trimmedText;

/**
 * Internal shared structure viewer; data sources and extra editor actions
 * belong to subclasses.
 */
public abstract class StructurePreviewScreen extends Screen {

    private static final int REQUIRED_BLOCK_COLUMNS = 10;
    private static final int REQUIRED_BLOCK_HORIZONTAL_SPACING = 20;
    private static final int REQUIRED_BLOCK_VERTICAL_SPACING = 20;
    private static final int REQUIRED_BLOCK_MAX_WIDTH = 220;
    private static final int MAIN_CARD_HEIGHT = 46;
    private static final int DYNAMIC_CARD_HEIGHT = 74;
    private static final int CARD_GAP = 4;
    private static final int INCLUDE_BUTTON_WIDTH = 20;
    private static final int INCLUDE_BUTTON_HEIGHT = 22;
    private static final ResourceLocation SETTINGS_BACKGROUND = ResourceLocation
            .fromNamespaceAndPath("mmcece", "textures/gui/button_2.png");
    private static final ResourceLocation SETTINGS_ICON = ResourceLocation
            .fromNamespaceAndPath("mmcece", "textures/gui/seetting.png");
    private final List<EditBox> lengthFields = new ArrayList<>();
    private LayerControls layers;
    private GuiButtons layerButtons;
    private int materialScroll;
    private final PreviewDisplayState preview = new PreviewDisplayState(new PreviewHost());
    private final PreviewLengthInputs lengthInputs = new PreviewLengthInputs(
            preview,
            this::retainedDynamicKeys,
            this::dynamicLengthChanged);
    private final PreviewCandidatePanel candidates = new PreviewCandidatePanel(preview);

    private final class PreviewHost implements PreviewDisplayState.Host {

        @Override
        public int initialLength(String key, int minimum, int maximum) {
            return initialDynamicLength(key, minimum, maximum);
        }

        @Override
        public boolean failed() {
            return previewFailed();
        }

        @Override
        public void cleared() {
            if (minecraft != null) {
                rebuildFields();
            }
        }

        @Override
        public void selectionPublished() {
            rebuildFields();
        }

        @Override
        public void sceneChanged() {
            pickReady = false;
            dragging = false;
            candidates.select(-1);
        }

        @Override
        public void showLayer(Integer layer) {
            StructurePreviewScreen.this.showLayer(layer);
        }
    }

    protected final boolean preparingPreview() {
        return preview.preparing();
    }

    @Nullable
    protected final Map<String, Integer> completedPreviewLengths(MachinePreviewDefinition expected) {
        return preview.completedLengths(expected);
    }

    protected final void receiveCatalogScene() {
        preview.receiveCatalogScene();
    }

    protected final void setPreview(MachinePreviewDefinition next, int nextColor) {
        preview.set(next, nextColor);
    }

    private final PreviewCamera camera = new PreviewCamera(89F);
    private final PreviewCamera modelCamera = new PreviewCamera(89F);
    private ViewerModelPreview model;
    private boolean showingModel;

    protected final void setMachinePreview(ClientMachineCatalog.Machine machine) {
        if (model != null) {
            model.close();
        }
        showingModel = false;
        modelCamera.reset();
        model = new ViewerModelPreview(machine);
        preview.setMachine(machine);
    }

    private boolean hasModel() {
        return model != null && model.available();
    }

    private PreviewCamera activeCamera() {
        return showingModel ? modelCamera : camera;
    }

    private int mainCardHeight() {
        return MAIN_CARD_HEIGHT + (hasModel() ? 22 : 0);
    }

    private ScreenRectangle modelButton(MaterialPanel panel, int cardY) {
        return new ScreenRectangle(panel.left() + 14, cardY + 17, panel.width() - 28, 18);
    }

    private void toggleModel() {
        showingModel = !showingModel;
        setFocused(null);
        dragging = false;
        pickReady = false;
        candidates.select(-1);
    }

    private boolean dragging, settingsOpen = true;
    private double dragDistance;
    private boolean pickReady;

    protected StructurePreviewScreen(Component title) {
        super(title);
    }

    protected Component headerTitle() {
        return title;
    }

    protected ItemStack headerIcon() {
        return ItemStack.EMPTY;
    }

    protected int headerControlsLeft(StructurePreviewPanel panel) {
        return panel.settingsButton().left();
    }

    protected final boolean showingStructure() {
        return preview.scene != null && !showingModel;
    }

    protected boolean highlightReplacements() {
        return false;
    }

    protected boolean canEditDynamicLengths() {
        return true;
    }

    protected int initialDynamicLength(String key, int minimum, int maximum) {
        return lengthInputs.initial(key, minimum, maximum);
    }

    protected final boolean previewFailed() {
        return lengthInputs.failed();
    }

    protected final String dynamicGroupKey(int index) {
        return preview.definition.segments().get(index).id();
    }

    /** Drafts may retain inputs for groups whose current world capture is empty. */
    protected Set<String> retainedDynamicKeys() {
        if (preview.definition == null) {
            return Set.of();
        }

        return Set.copyOf(preview.definition.segments().stream().map(segment -> segment.id()).toList());
    }

    /**
     * Accepted input is a desired length; the incremental layout may still fail.
     */
    protected void dynamicLengthChanged(String key, int acceptedLength) {}

    protected record GroupAction(Component label, Runnable action) {

        public GroupAction {
            Objects.requireNonNull(label);
            Objects.requireNonNull(action);
        }
    }

    @Nullable
    protected GroupAction dynamicGroupAction(String key) {
        return null;
    }

    /** Register subclass widgets again after the shared controls are reconciled. */
    protected void rebuildAdditionalWidgets() {}

    protected record PreviewArea(int left, int top, int width, int height) {

        public PreviewArea {
            if (width < 0 || height < 0) {
                throw new IllegalArgumentException("Negative preview area");
            }
        }

        public boolean contains(double x, double y) {
            return x >= left && x < (double) left + width && y >= top && y < (double) top + height;
        }
    }

    protected PreviewArea previewArea(StructurePreviewPanel panel) {
        return new PreviewArea(
                panel.left() + 8,
                panel.top() + 48,
                Math.max(0, panel.width() - 16),
                Math.max(0, panel.height() - 90 - footerHeight()));
    }

    protected final boolean materialListVisible() {
        return settingsOpen && preview.selection != null;
    }

    protected final int materialListWidth(StructurePreviewPanel parent) {
        return materialPanelWidth(parent.width() - 36);
    }

    protected void onPreviewBlockSelected(PreviewSceneData.Entry entry) {}

    /** Extra bottom space, below the shared layer controls. */
    protected int footerHeight() {
        return 0;
    }

    /**
     * Prepares source snapshots inside the shared tick budget and returns remaining
     * work.
     */
    protected int preparePreview(int budget, long deadline) {
        return budget;
    }

    protected final void resetPreviewCamera() {
        activeCamera().reset();
        dragging = false;
        dragDistance = 0;
        pickReady = false;
    }

    protected Component mainGroupTitle() {
        return tr("main_structure");
    }

    protected Component dynamicGroupTitle(int index) {
        return tr("dynamic_layers", preview.definition.segments().get(index).id());
    }

    @Override
    protected void init() {
        layers = layerControls();
        layerButtons = new GuiButtons(GuiButtons.Style.PREVIEW);
        layerButtons
                .addButton(0, 0, 0, 22, 18, ButtonPresets.PREVIOUS, () -> adjacentLayer(false) != null, () -> moveLayer(false));
        layerButtons.addButton(
                layers.nextX() - layers.left(),
                0,
                0,
                22,
                18,
                ButtonPresets.NEXT,
                () -> adjacentLayer(true) != null,
                () -> moveLayer(true));
        preview.lastCycle = Util.getMillis();
        var previous = preview.selection;
        preview.receiveCatalogScene();
        if (previous == preview.selection) {
            rebuildFields();
        }
    }

    private void rebuildFields() {
        var focused = getFocused();
        if (focused == null) {
            for (var input : lengthInputs.fields()) {
                if (input.isFocused()) {
                    focused = input;
                    break;
                }
            }
        }
        clearWidgets();
        lengthFields.clear();
        var keys = new HashSet<>(retainedDynamicKeys());
        keys.add("");
        if (preview.definition != null && preview.selection != null) {
            for (int i = 0; i < preview.definition.segments().size(); i++) {
                String key = preview.definition.segments().get(i).id();
                if (canEditDynamicLengths()) {
                    lengthFields.add(addWidget(lengthInputs.reconcile(font, dynamicGroupTitle(i), key, i, keys)));
                }
            }
        }
        lengthInputs.retain(keys);
        preview.includedGroups.keySet().retainAll(keys);
        rebuildAdditionalWidgets();
        if (focused != null && children().contains(focused)) {
            setFocused(focused);
        }
        positionFields(materialPanel());
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("jei.mmcece." + key, args);
    }

    @Override
    public void tick() {
        if (minecraft.level == null) {
            onClose();
            return;
        }
        long deadline = System.nanoTime() + 2_000_000L;
        int budget = Math.clamp(preparePreview(2048, deadline), 0, 2048);
        preview.tick(budget, deadline);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        var panel = StructurePreviewPanel.forScreen(width, height);
        int left = panel.left();
        int top = panel.top();
        int panelWidth = panel.width();
        panel.drawBackground(graphics);
        if (showingModel && !hasModel()) {
            showingModel = false;
        }
        var area = previewArea(panel);
        if (preview.scene != null) {
            drawScene(graphics, area);
        }
        panel.drawHeader(graphics, font, headerTitle(), headerIcon(), headerControlsLeft(panel));
        if (preview.selection == null) {
            if (preview.pendingSelection != null) {
                String message;
                int color;
                if (previewFailed()) {
                    message = "dynamic_invalid";
                    color = 0xFFAA0000;
                } else {
                    message = "dynamic_building";
                    color = 0xFF606060;
                }
                graphics.drawString(font, tr(message), left + 18, top + 34, color, false);
            }
            return;
        }
        drawStatistics(graphics, left, top, panelWidth);
        drawHeaderButton(graphics, panel.settingsButton(), SETTINGS_ICON, "required_blocks", mouseX, mouseY);
        var materials = materialPanel();
        positionFields(materials);
        if (settingsOpen) {
            drawRequiredBlocks(graphics, materials, mouseX, mouseY, partialTick);
        }
        candidates.draw(graphics, font, area, mouseX, mouseY);
        if (!showingModel) {
            drawLayerControls(graphics, mouseX, mouseY);
        }
        if (mouseX >= left + 18 && mouseX < left + panelWidth - 18 && mouseY >= top + 32 && mouseY < top + 44) {
            graphics.renderTooltip(
                    font,
                    List.of(statisticsText(), tr("details.statistics_help")),
                    Optional.empty(),
                    mouseX,
                    mouseY);
        }
    }

    private Component statisticsText() {
        if (previewFailed()) {
            return tr("dynamic_invalid");
        }
        if (preparingPreview() || preview.statistics == null) {
            return tr("details.statistics_pending");
        }
        if (showingModel || preview.shownY == null) {
            return tr(
                    "details.dimensions",
                    preview.statistics.width(),
                    preview.statistics.height(),
                    preview.statistics.depth(),
                    preview.statistics.blocks());
        }
        return tr(
                "details.dimensions_layer",
                preview.statistics.width(),
                preview.statistics.height(),
                preview.statistics.depth(),
                preview.statistics.blocks(),
                preview.statistics.layers().getOrDefault(preview.shownY, 0));
    }

    private void drawStatistics(GuiGraphics graphics, int left, int top, int panelWidth) {
        trimmedText(graphics, font, statisticsText(), left + 18, top + 34, Math.max(0, panelWidth - 36), 0xFF404040);
    }

    protected record LayerControls(int left, int top, int labelWidth) {

        public LayerControls {}

        int labelX() {
            return left + 26;
        }

        int nextX() {
            return labelX() + labelWidth + 4;
        }

        int allX() {
            return nextX() + 26;
        }

        boolean contains(double x, double y) {
            return x >= left && x < allX() + 52 && y >= top && y < top + 18;
        }
    }

    protected LayerControls layerControls() {
        var panel = StructurePreviewPanel.forScreen(width, height);
        int labelWidth = Math.max(40, Math.min(116, panel.width() - 132));
        int controlsWidth = labelWidth + 108;
        return new LayerControls(
                panel.left() + (panel.width() - controlsWidth) / 2,
                panel.top() + panel.height() - 28 - footerHeight(),
                labelWidth);
    }

    private Integer adjacentLayer(boolean next) {
        if (preview.statistics == null || preview.statistics.layers().isEmpty()) {
            return null;
        }
        var levels = preview.statistics.layers();
        if (preview.shownY == null) {
            return next ? levels.firstKey() : levels.lastKey();
        }

        return next ? levels.higherKey(preview.shownY) : levels.lowerKey(preview.shownY);
    }

    private void showLayer(Integer layer) {
        preview.shownY = layer;
        pickReady = false;
        dragging = false;
        candidates.select(-1);
    }

    private void moveLayer(boolean next) {
        var layer = adjacentLayer(next);
        if (layer != null) {
            showLayer(layer);
        }
    }

    private void drawLayerControls(GuiGraphics graphics, int mouseX, int mouseY) {
        var controls = layers;
        layerButtons.draw(graphics, font, controls.left(), controls.top(), mouseX, mouseY);
        Component label;
        int allColor;
        if (preview.shownY == null) {
            label = tr("details.layer_all");
            allColor = 0xFF888888;
        } else {
            label = tr("details.layer_current", preview.shownY);
            allColor = 0xFF202020;
        }

        GuiTextures.blitNineSlice(
                graphics,
                GuiTextures.LEGACY_BUTTON,
                controls.labelX(),
                controls.top(),
                controls.labelWidth(),
                18);

        String visible = font.plainSubstrByWidth(label.getString(), controls.labelWidth() - 8);

        graphics.drawString(
                font,
                visible,
                controls.labelX() + (controls.labelWidth() - font.width(visible)) / 2,
                controls.top() + 5,
                0xFF404040,
                false);

        GuiTextures.blitNineSlice(graphics, GuiTextures.LEGACY_BUTTON, controls.allX(), controls.top(), 52, 18);

        var all = tr("details.layer_show_all");

        graphics.drawString(
                font,
                all,
                controls.allX() + (52 - font.width(all)) / 2,
                controls.top() + 5,
                allColor,
                false);

        if (controls.contains(mouseX, mouseY)) {
            Component action;
            if (mouseX < controls.labelX()) {
                action = tr("details.layer_previous");
            } else if (mouseX >= controls.allX()) {
                action = tr("details.layer_show_all");
            } else if (mouseX >= controls.nextX()) {
                action = tr("details.layer_next");
            } else {
                action = label;
            }
            graphics.renderTooltip(font, List.of(action, tr("details.layer_help")), Optional.empty(), mouseX, mouseY);
        }
    }

    protected final void drawHeaderButton(GuiGraphics graphics, ScreenRectangle button, ResourceLocation icon, String tooltip, int mouseX, int mouseY) {
        int x = button.left();
        int y = button.top();
        GuiPanelDraw.at(graphics, x, y, 0, button.width(), button.height(), draw -> {
            draw.background(SETTINGS_BACKGROUND, 20, 22);
            draw.region(icon, 2, 3, 0, 0, 16, 16, 16, 16);
        });
        if (button.containsPoint(mouseX, mouseY)) {
            graphics.renderOutline(x, y, button.width(), button.height(), 0xFF205A70);
            graphics.renderTooltip(font, tr(tooltip), mouseX, mouseY);
        }
    }

    private record MaterialPanel(int left, int top, int width, int height, int contentHeight) {

        ScreenRectangle step(int cardY, boolean increase) {
            return new ScreenRectangle(increase ? left + width - 36 : left + 14, cardY + 17, 22, 18);
        }

        ScreenRectangle include(int cardY, int cardHeight) {
            int x = left + width - 16 - INCLUDE_BUTTON_WIDTH;
            int y = cardY + cardHeight - INCLUDE_BUTTON_HEIGHT - 5;
            return new ScreenRectangle(x, y, INCLUDE_BUTTON_WIDTH, INCLUDE_BUTTON_HEIGHT);
        }

        int bodyTop() {
            return top + 24;
        }

        int bodyBottom() {
            return top + height - 18;
        }

        int maximumScroll() {
            return Math.max(0, contentHeight - (bodyBottom() - bodyTop()));
        }

        boolean contains(double x, double y) {
            return x >= left && x < left + width && y >= top && y < top + height;
        }

        boolean bodyContains(double x, double y) {
            return contains(x, y) && y >= bodyTop() && y < bodyBottom();
        }
    }

    protected int materialPanelWidth(int availableWidth) {
        return Math.max(120, Math.min(REQUIRED_BLOCK_MAX_WIDTH, availableWidth));
    }

    private MaterialPanel materialPanel() {
        var parent = StructurePreviewPanel.forScreen(width, height);
        int panelWidth = materialListWidth(parent);
        int contentHeight = contentHeight(panelWidth);
        int panelHeight = Math.max(74, Math.min(parent.height() - 92 - footerHeight(), contentHeight + 42));
        return new MaterialPanel(
                parent.left() + parent.width() - panelWidth - 18,
                parent.top() + 58,
                panelWidth,
                panelHeight,
                contentHeight);
    }

    private int materialColumns(int panelWidth) {
        return Math.max(1, Math.min(REQUIRED_BLOCK_COLUMNS, (panelWidth - 16) / REQUIRED_BLOCK_HORIZONTAL_SPACING));
    }

    private int dynamicGroups() {
        return preview.definition == null ? 0 : preview.definition.segments().size();
    }

    private int dynamicCardHeight(int index) {
        int height = canEditDynamicLengths() ? DYNAMIC_CARD_HEIGHT : MAIN_CARD_HEIGHT;
        if (dynamicGroupAction(preview.definition.segments().get(index).id()) != null) {
            height += 22;
        }

        return height;
    }

    private int dynamicCardOffset(int index) {
        int offset = mainCardHeight() + CARD_GAP;
        for (int i = 0; i < index; i++) {
            offset += dynamicCardHeight(i) + CARD_GAP;
        }
        return offset;
    }

    private int contentHeight(int panelWidth) {
        if (preview.selection == null) {
            return 0;
        }
        int columns = materialColumns(panelWidth);
        int rows = Math.max(1, (preview.selection.materials().size() + columns - 1) / columns);
        return dynamicCardOffset(dynamicGroups()) + 18 + rows * REQUIRED_BLOCK_VERTICAL_SPACING + 4;
    }

    private void positionFields(MaterialPanel panel) {
        materialScroll = Math.clamp(materialScroll, 0, panel.maximumScroll());
        int offset = mainCardHeight() + CARD_GAP;
        for (int i = 0; i < lengthFields.size(); i++) {
            var field = lengthFields.get(i);
            int y = panel.bodyTop() - materialScroll + offset + 17;
            offset += dynamicCardHeight(i) + CARD_GAP;
            field.setX(panel.left() + 40);
            field.setY(y);
            field.setWidth(panel.width() - 80);
            field.visible = settingsOpen && y >= panel.bodyTop() && y + 18 <= panel.bodyBottom();
            if (!field.visible && field.isFocused()) {
                setFocused(null);
            }
        }
    }

    private void drawRequiredBlocks(GuiGraphics graphics, MaterialPanel panel, int mouseX, int mouseY, float partialTick) {
        graphics.fill(panel.left(), panel.top(), panel.left() + panel.width(), panel.top() + panel.height(), 0xE6D5D5D5);
        graphics.renderOutline(panel.left(), panel.top(), panel.width(), panel.height(), 0xFF555555);
        graphics.drawString(font, tr("required_blocks"), panel.left() + 8, panel.top() + 8, 0xFF202020, false);
        graphics.drawString(font, "X", panel.left() + panel.width() - 16, panel.top() + 8, 0xFF202020, false);
        var body = new ScreenRectangle(
                panel.left() + 2,
                panel.bodyTop(),
                panel.width() - 4,
                panel.bodyBottom() - panel.bodyTop());
        var tooltip = GuiPanelDraw
                .clipped(graphics, body, () -> drawMaterials(graphics, panel, mouseX, mouseY, partialTick));
        String status;
        int statusColor;
        if (previewFailed()) {
            status = "dynamic_invalid";
            statusColor = 0xFFAA0000;
        } else if (preparingPreview()) {
            status = "dynamic_building";
            statusColor = 0xFF606060;
        } else {
            status = "materials_help";
            statusColor = 0xFF606060;
        }
        int statusY = panel.top() + panel.height() - 12;
        trimmedText(
                graphics,
                font,
                tr(status),
                panel.left() + 6,
                statusY,
                panel.width() - 12,
                statusColor);
        int maxScroll = panel.maximumScroll();
        if (maxScroll > 0) {
            int track = panel.bodyBottom() - panel.bodyTop();
            int thumb = Math.max(12, track * track / panel.contentHeight());
            int y = panel.bodyTop() + (track - thumb) * materialScroll / maxScroll;
            graphics.fill(panel.left() + panel.width() - 4, y, panel.left() + panel.width() - 2, y + thumb, 0xFF707070);
        }
        if (!tooltip.isEmpty()) {
            graphics.renderTooltip(font, tooltip, Optional.empty(), mouseX, mouseY);
        }
    }

    private List<Component> drawMaterials(GuiGraphics graphics, MaterialPanel panel, int mouseX, int mouseY, float partialTick) {
        List<Component> tooltip = List.of();
        int firstY = panel.bodyTop() - materialScroll;
        int mainHeight = mainCardHeight();
        drawCard(graphics, panel, firstY, mainHeight, mainGroupTitle(), 0);
        if (hasModel()) {
            var button = modelButton(panel, firstY);
            boolean hovered = panel.bodyContains(mouseX, mouseY) && button.containsPoint(mouseX, mouseY);
            GuiButtons.Style.PREVIEW.draw(
                    graphics,
                    font,
                    button.left(),
                    button.top(),
                    button.width(),
                    button.height(),
                    tr(showingModel ? "back_to_structure" : "model_preview"),
                    true,
                    hovered);
        }
        int nextY = firstY + mainHeight + CARD_GAP;
        for (int i = 0; i < dynamicGroups(); i++) {
            int cardHeight = dynamicCardHeight(i);
            int y = nextY;
            nextY += cardHeight + CARD_GAP;
            if (y + cardHeight <= panel.bodyTop() || y >= panel.bodyBottom()) {
                continue;
            }
            var segment = preview.definition.segments().get(i);
            drawCard(graphics, panel, y, cardHeight, dynamicGroupTitle(i), i + 1);
            if (canEditDynamicLengths()) {
                int amount = hasShiftDown() ? 4 : 1;
                int length = lengthInputs.desiredLength(i);
                drawStepButton(graphics, panel.step(y, false), "-" + amount, length > segment.minimum(), mouseX, mouseY);
                drawStepButton(graphics, panel.step(y, true), "+" + amount, length < segment.maximum(), mouseX, mouseY);
                lengthFields.get(i).render(graphics, mouseX, mouseY, partialTick);
                if (panel.bodyContains(mouseX, mouseY) && mouseY >= y && mouseY < y + 38) {
                    tooltip = List.of(
                            dynamicGroupTitle(i),
                            tr("dynamic_range", segment.minimum(), segment.maximum()),
                            tr("dynamic_step_help"));
                }
            }
            var action = dynamicGroupAction(segment.id());
            if (action != null) {
                var button = groupActionBounds(panel, y, cardHeight, action);
                int x = button.left(), top = button.top(), width = button.width();
                GuiTextures.blitNineSlice(graphics, GuiTextures.LEGACY_BUTTON, x, top, width, button.height());
                trimmedText(graphics, font, action.label(), x + 4, top + 5, width - 8, 0xFF202020);
                if (panel.bodyContains(mouseX, mouseY) && button.containsPoint(mouseX, mouseY)) {
                    graphics.renderOutline(x, top, width, button.height(), 0xFF205A70);
                    tooltip = List.of(action.label());
                }
            }
        }
        int materialsY = nextY;

        graphics.drawString(font, tr("required_blocks"), panel.left() + 8, materialsY + 3, 0xFF202020, false);
        int columns = materialColumns(panel.width());
        int index = 0;
        for (var entry : preview.selection.materials().entrySet()) {
            int x = panel.left() + 8 + index % columns * REQUIRED_BLOCK_HORIZONTAL_SPACING;
            int y = materialsY + 18 + index / columns * REQUIRED_BLOCK_VERTICAL_SPACING;
            index++;
            if (y + 18 <= panel.bodyTop() || y >= panel.bodyBottom()) {
                continue;
            }
            var stack = new ItemStack(entry.getKey(), entry.getValue());
            graphics.renderItem(stack, x, y);
            graphics.renderItemDecorations(font, stack, x, y);
            if (panel.bodyContains(mouseX, mouseY) && mouseX >= x && mouseX < x + 18 && mouseY >= y && mouseY < y + 18) {
                tooltip = Screen.getTooltipFromItem(minecraft, stack);
            }
        }
        if (preview.selection.materials().isEmpty()) {
            graphics.drawString(font, tr("materials_empty"), panel.left() + 8, materialsY + 20, 0xFF606060, false);
        }
        return tooltip;
    }

    private ScreenRectangle groupActionBounds(MaterialPanel panel, int cardY, int cardHeight, GroupAction action) {
        int width = Math.max(20, Math.min(panel.width() - 28, Math.max(40, font.width(action.label()) + 12)));
        return new ScreenRectangle(panel.left() + 14, cardY + cardHeight - 51, width, 18);
    }

    private void drawCard(GuiGraphics graphics, MaterialPanel panel, int y, int height, Component title, int group) {
        int x = panel.left() + 8;
        int width = panel.width() - 16;
        graphics.fill(x, y, x + width, y + height, 0xFFC6C6C6);
        graphics.renderOutline(x, y, width, height, 0xFF555555);
        int stripeColor, textColor;
        String inclusion;
        if (preview.selection.included(group)) {
            stripeColor = 0xFF52984A;
            textColor = 0xFF2F721B;
            inclusion = "included_yes";
        } else {
            stripeColor = 0xFF888888;
            textColor = 0xFF606060;
            inclusion = "included_no";
        }
        graphics.fill(x + 1, y + 1, x + width - 1, y + 3, stripeColor);
        trimmedText(graphics, font, title, x + 6, y + 6, width - 12, 0xFF202020);
        var button = panel.include(y, height);
        int textY = button.top() + (button.height() - font.lineHeight) / 2;
        graphics.drawString(font, tr("include_materials"), x + 6, textY, 0xFF202020, false);
        GuiPanelDraw.region(
                graphics,
                SETTINGS_BACKGROUND,
                button.left(),
                button.top(),
                0,
                0,
                INCLUDE_BUTTON_WIDTH,
                INCLUDE_BUTTON_HEIGHT,
                INCLUDE_BUTTON_WIDTH,
                INCLUDE_BUTTON_HEIGHT);
        var text = tr(inclusion);
        graphics.drawString(
                font,
                text,
                button.left() + (button.width() - font.width(text)) / 2,
                textY,
                textColor,
                false);
    }

    private void drawStepButton(GuiGraphics graphics, ScreenRectangle button, String text, boolean active, int mouseX, int mouseY) {
        var label = Component.literal(text);
        boolean hovered = button.containsPoint(mouseX, mouseY);
        GuiButtons.Style.PREVIEW
                .draw(graphics, font, button.left(), button.top(), button.width(), button.height(), label, active, hovered);
    }

    private void drawScene(GuiGraphics graphics, PreviewArea area) {
        if (area.width() == 0 || area.height() == 0) {
            pickReady = false;
            return;
        }
        if (showingModel) {
            pickReady = false;
            int usable = area.width();
            if (settingsOpen) {
                usable -= materialListWidth(StructurePreviewPanel.forScreen(width, height)) + 14;
            }
            int modelWidth = usable > 0 ? usable : area.width();
            var viewport = new PreviewViewport(area.left(), area.top(), modelWidth, area.height(), 1);
            var clip = new ScreenRectangle(area.left(), area.top(), modelWidth, area.height());
            graphics.flush();
            if (GuiPanelDraw.clipped(graphics, clip, () -> model.draw(graphics.pose(), viewport, modelCamera))) {
                return;
            }
            showingModel = false;
        }
        float available = Math.min(area.width(), area.height());
        float baseScale = Math.max(.01F, Math.min(24F, available * .55F / preview.statistics.extent()));

        preview.renderer.render(
                graphics,
                new PreviewViewport(area.left(), area.top(), area.width(), area.height(), baseScale),
                camera,
                preview.shownY == null ? PreviewRenderer.ALL_LAYERS : preview.shownY,
                preview.step,
                highlightReplacements());

        pickReady = true;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (preview.selection == null) {
            return super.mouseClicked(x, y, button);
        }
        var settings = StructurePreviewPanel.forScreen(width, height).settingsButton();
        if (button == 0 && settings.containsPoint((int) Math.floor(x), (int) Math.floor(y))) {
            settingsOpen = !settingsOpen;
            positionFields(materialPanel());
            return true;
        }
        if (!showingModel && layers.contains(x, y)) {
            setFocused(null);
            if (button == 0) {
                if (!layerButtons.click(layers.left(), layers.top(), x, y) && x >= layers.allX()) {
                    showLayer(null);
                }
            }
            return true;
        }
        var area = previewArea(StructurePreviewPanel.forScreen(width, height));
        var candidatePanel = candidates.panel(area);
        if (candidatePanel != null && candidatePanel.contains(x, y)) {
            setFocused(null);
            if (button == 0 && candidatePanel.closeContains(x, y)) {
                candidates.select(-1);
            }
            return true;
        }
        var panel = materialPanel();
        positionFields(panel);
        if (settingsOpen && panel.contains(x, y)) {
            if (button == 0 && x >= panel.left() + panel.width() - 24 && y < panel.top() + 24) {
                settingsOpen = false;
                positionFields(panel);
                return true;
            }
            if (panel.bodyContains(x, y)) {
                if (button == 0 && clickMaterialControl(panel, x, y)) {
                    return true;
                }
                if (super.mouseClicked(x, y, button)) {
                    return true;
                }
            }
            setFocused(null);
            return true;
        }
        if (area.contains(x, y)) {
            setFocused(null);
            dragging = true;
            dragDistance = 0;
            return true;
        }
        return super.mouseClicked(x, y, button);
    }

    private boolean clickMaterialControl(MaterialPanel panel, double x, double y) {
        double localY = y - panel.bodyTop() + materialScroll;
        int pixelX = (int) Math.floor(x), pixelY = (int) Math.floor(localY);
        int group;
        int cardY;
        int cardHeight;
        if (localY >= 0 && localY < mainCardHeight()) {
            if (hasModel() && modelButton(panel, 0).containsPoint(pixelX, pixelY)) {
                toggleModel();
                return true;
            }
            group = 0;
            cardY = 0;
            cardHeight = mainCardHeight();
        } else {
            int segment = -1;
            cardHeight = 0;
            int offset = mainCardHeight() + CARD_GAP;
            for (int i = 0; i < dynamicGroups(); i++) {
                cardHeight = dynamicCardHeight(i);
                if (localY >= offset && localY < offset + cardHeight) {
                    segment = i;
                    break;
                }
                offset += cardHeight + CARD_GAP;
            }
            if (segment < 0) {
                return false;
            }
            if (!retainedDynamicKeys().contains(dynamicGroupKey(segment))) {
                return true;
            }
            group = segment + 1;
            cardY = offset;
            var action = dynamicGroupAction(preview.definition.segments().get(segment).id());
            if (action != null && groupActionBounds(panel, cardY, cardHeight, action).containsPoint(pixelX, pixelY)) {
                setFocused(null);
                action.action().run();
                return true;
            }
            if (canEditDynamicLengths()) {
                int direction = 0;
                if (panel.step(cardY, false).containsPoint(pixelX, pixelY)) {
                    direction = -1;
                } else if (panel.step(cardY, true).containsPoint(pixelX, pixelY)) {
                    direction = 1;
                }
                if (direction != 0) {
                    var bounds = preview.definition.segments().get(segment);
                    long value = lengthInputs.desiredLength(segment) + (long) direction * (hasShiftDown() ? 4 : 1);
                    lengthFields.get(segment).setValue(Long.toString(Math.clamp(value, bounds.minimum(), bounds.maximum())));
                    setFocused(null);
                    return true;
                }
            }
        }
        if (panel.include(cardY, cardHeight).containsPoint(pixelX, pixelY)) {
            preview.selection.toggleIncluded(group);
            String groupKey = "";
            if (group != 0) {
                groupKey = preview.definition.segments().get(group - 1).id();
            }
            preview.includedGroups.put(groupKey, preview.selection.included(group));
            setFocused(null);
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (!dragging) {
            return super.mouseDragged(x, y, button, dx, dy);
        }
        if (button == 0) {
            dragDistance += Math.abs(dx) + Math.abs(dy);
            if (showingModel || preview.shownY == null) {
                activeCamera().rotate(dx, dy);
            } else {
                activeCamera().pan(dx, dy);
            }
        } else {
            activeCamera().pan(dx, dy);
        }
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (!dragging) {
            return super.mouseReleased(x, y, button);
        }
        PreviewSceneData.Entry picked = null;
        if (button == 0 && dragDistance <= 4 && preview.scene != null && pickReady && previewArea(StructurePreviewPanel.forScreen(width, height)).contains(x, y)) {
            candidates.select(preview.renderer.pick(x, y));
            if (candidates.selected() >= 0) {
                picked = preview.scene.entries().get(candidates.selected());
            }
        }
        dragging = false;
        if (picked != null) {
            onPreviewBlockSelected(picked);
        }
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (getFocused() instanceof EditBox) {
            return super.keyPressed(keyCode, scanCode, modifiers);
        }
        if (keyCode == GLFW.GLFW_KEY_R) {
            resetPreviewCamera();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_X && settingsOpen) {
            settingsOpen = false;
            positionFields(materialPanel());
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_X && candidates.selected() >= 0) {
            candidates.select(-1);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        if (preview.selection == null) {
            return super.mouseScrolled(x, y, scrollX, scrollY);
        }
        if (!showingModel && layers.contains(x, y)) {
            if (scrollY != 0) {
                moveLayer(scrollY < 0);
            }
            return true;
        }
        var area = previewArea(StructurePreviewPanel.forScreen(width, height));
        var candidatePanel = candidates.panel(area);
        if (candidatePanel != null && candidatePanel.contains(x, y)) {
            candidates.scroll(candidatePanel, scrollY);
            return true;
        }
        var panel = materialPanel();
        if (settingsOpen && panel.contains(x, y)) {
            materialScroll = (int) Math.clamp(materialScroll - Math.round(scrollY * 20), 0, panel.maximumScroll());
            positionFields(panel);
            return true;
        }
        if (!area.contains(x, y)) {
            return super.mouseScrolled(x, y, scrollX, scrollY);
        }
        activeCamera().zoomBy(scrollY);
        return true;
    }

    @Override
    public void removed() {
        dragging = false;
        if (model != null) {
            model.close();
        }
        preview.release();
        super.removed();
    }
}
