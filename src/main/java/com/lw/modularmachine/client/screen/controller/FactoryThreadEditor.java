package com.lw.modularmachine.client.screen.controller;

import com.lw.modularmachine.api.client.gui.DraggablePanel;
import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.client.resource.ChemicalDisplay;
import com.lw.modularmachine.client.screen.IntegerFields;
import com.lw.modularmachine.client.screen.controller.FactoryControllerScreen.PendingAction;
import com.lw.modularmachine.client.ui.UiEvent;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeRegistries;
import com.lw.modularmachine.menu.controller.FactoryControllerMenu;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.util.client.gui.ButtonPresets;
import com.lw.modularmachine.util.client.gui.GuiButtons;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;
import com.lw.modularmachine.util.client.gui.GuiTextures;
import com.lw.modularmachine.util.client.gui.PanelDragHandle;
import com.lw.modularmachine.util.client.search.NameSearch;
import com.lw.modularmachine.util.minecraft.text.ControllerStatusFormat;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;

import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.lw.modularmachine.client.screen.controller.FactoryControllerScreen.parallelText;

/** Modal editor instance. The menu remains the sole source for rows and edit receipts. */
final class FactoryThreadEditor {

    private final FactoryControllerScreen screen;
    private final FactoryControllerMenu menu;
    private Font font;
    private Minecraft minecraft;

    FactoryThreadEditor(FactoryControllerScreen screen) {
        this.screen = screen;
        menu = screen.getMenu();
    }

    boolean open() {
        return editor != null;
    }

    private static final int FONT_COLOR = 0x222222;
    private static final int EDITOR_WIDTH = 268, EDITOR_HEIGHT = 201, RECIPES_PER_PAGE = 3;
    private static final int CLOSE_X = 240, CLOSE_Y = 4, UNLOCK_Y = 24;
    private static final GuiTextures.NineSlice EDITOR_BACKGROUND = new GuiTextures.NineSlice(
            ResourceLocation.fromNamespaceAndPath("mmcece", "textures/gui/button_2.png"),
            20,
            22,
            4);
    private final NameSearch nameSearch = new NameSearch();
    private ThreadEditorPanel editor;
    private EditBox search, parallel;
    private List<RecipeHolder<MachineRecipe>> recipes = List.of(), filteredRecipes = List.of();
    private Map<ResourceLocation, Component> recipeLabels = Map.of();
    private Map<ResourceLocation, List<String>> recipeSearchNames = Map.of();
    private int recipePage;
    private PendingAction pending;
    private Component editorMessage = Component.empty();

    private final class ThreadEditorPanel implements DraggablePanel {

        private final String threadId;
        private final ResourceLocation machine;
        private long generation;
        private int lastIntent;
        private final PanelDragHandle handle = PanelDragHandle.topRight(this, EDITOR_WIDTH - CLOSE_X + 4, CLOSE_Y);
        private final GuiButtons buttons = new GuiButtons();
        private int left, top;

        private ThreadEditorPanel(MachinePayloads.FactoryStatusThread thread) {
            threadId = thread.threadId();
            machine = thread.machineId();
            generation = menu.status().generation();
            lastIntent = thread.parallelIntent();
            buttons.addButton(CLOSE_X, CLOSE_Y, 0, 20, 16, ButtonPresets.CLOSE, FactoryThreadEditor.this::closeEditor);
            buttons.addButton(
                    190,
                    UNLOCK_Y,
                    0,
                    70,
                    16,
                    ButtonPresets.text(() -> tr("unlock")),
                    () -> canUnlock(editedThread()),
                    () -> sendAction(MachinePayloads.FactoryAction.SET_LOCKED_RECIPE, null));
            buttons.addButton(8, 42, 0, 80, 18, ButtonPresets.text(() -> {
                var current = editedThread();
                return tr(current != null && current.enabled() ? "disable" : "enable");
            }), () -> canEdit(editedThread()), () -> sendAction(MachinePayloads.FactoryAction.SET_ENABLED, null));
            buttons.addButton(
                    218,
                    42,
                    0,
                    42,
                    18,
                    ButtonPresets.text(() -> tr("apply")),
                    () -> canApplyParallel(editedThread()),
                    () -> sendAction(MachinePayloads.FactoryAction.SET_PARALLEL_LIMIT, null));
            buttons.addButton(
                    200,
                    70,
                    0,
                    60,
                    18,
                    ButtonPresets.text(() -> tr("search")),
                    FactoryThreadEditor.this::restartSearch);
            buttons.addButton(8, 173, 0, 24, 16, ButtonPresets.PREVIOUS, () -> recipePage > 0, () -> recipePage--);
            buttons
                    .addButton(94, 173, 0, 24, 16, ButtonPresets.NEXT, () -> recipePage + 1 < recipePages(), () -> recipePage++);
        }

        @Override
        public ScreenRectangle bounds() {
            return new ScreenRectangle(left, top, EDITOR_WIDTH, EDITOR_HEIGHT);
        }

        @Override
        public void setPosition(int left, int top) {
            this.left = left;
            this.top = top;
            search.setPosition(left + 8, top + 70);
            parallel.setPosition(left + 152, top + 42);
        }
    }

    void init(Minecraft minecraft, Font font) {
        this.minecraft = minecraft;
        this.font = font;
        if (editor != null) {
            var thread = editedThread();
            if (thread == null || !thread.machineId().equals(editor.machine)) {
                closeEditor();
            } else {
                tick();
                installEditor(thread, editor.left, editor.top, search.getValue(), parallel.getValue());
            }
        }
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("gui.mmcece.factory_thread." + key, args);
    }

    public @Nullable ScreenRectangle threadEditorBounds() {
        return editor == null ? null : editor.bounds();
    }

    private MachinePayloads.FactoryStatusThread editedThread() {
        return editor == null ? null : menu.thread(editor.threadId);
    }

    void openEditor(MachinePayloads.FactoryStatusThread thread, int leftPos, int topPos) {
        recipePage = 0;
        pending = null;
        editorMessage = Component.empty();
        installEditor(thread, leftPos + 6, topPos + 6, "", parallelText(thread.parallelIntent()));
        refreshRecipes();
    }

    private void removeEditorFields() {
        if (search != null) {
            screen.removeEditorWidget(search);
        }
        if (parallel != null) {
            screen.removeEditorWidget(parallel);
        }
    }

    private void installEditor(MachinePayloads.FactoryStatusThread thread, int left, int top, String query, String parallelText) {
        removeEditorFields();
        search = new EditBox(font, 0, 0, 186, 18, tr("search"));
        search.setMaxLength(256);
        search.setValue(query);
        search.setResponder(value -> {
            recipePage = 0;
            filterRecipes(value);
        });
        screen.addEditorWidget(search);
        parallel = IntegerFields.create(font, 0, 0, 58, 18, tr("parallel"));
        parallel.setHint(tr("parallel_auto"));
        parallel.setValue(parallelText);
        parallel.setResponder(value -> parallel.setTextColor(parallelValue() > 0 ? 0xFFE0E0E0 : 0xFFFF7777));
        screen.addEditorWidget(parallel);
        editor = new ThreadEditorPanel(thread);
        editor.setPosition(
                Math.clamp(left, 0, Math.max(0, screen.width - EDITOR_WIDTH)),
                Math.clamp(top, 0, Math.max(0, screen.height - EDITOR_HEIGHT)));
        screen.setFocused(null);
        screen.setDragging(false);
    }

    void closeEditor() {
        removeEditorFields();
        screen.setFocused(null);
        screen.setDragging(false);
        search = null;
        parallel = null;
        editor = null;
        recipes = List.of();
        filteredRecipes = List.of();
        recipeLabels = Map.of();
        recipeSearchNames = Map.of();
        pending = null;
    }

    private void refreshRecipes() {
        var connection = minecraft.getConnection();
        recipes = connection == null ? List.of() : connection.getRecipeManager()
                .getAllRecipesFor(MachineRecipeRegistries.ITEM_TYPE.get()).stream()
                .filter(
                        holder -> holder.value().machineId().equals(editor.machine) && RecipeExecutionOptions.validRecipeId(holder.id()) && holder.value().executionOptions().accepts(editor.threadId))
                .sorted(Comparator.comparing(holder -> holder.id().toString())).toList();
        recipeLabels = recipes.stream()
                .collect(Collectors.toUnmodifiableMap(RecipeHolder::id, holder -> recipeLabel(holder.value())));
        recipeSearchNames = recipes.stream()
                .collect(Collectors.toUnmodifiableMap(RecipeHolder::id, holder -> recipeNames(holder.value())));
        filterRecipes(search.getValue());
    }

    private void restartSearch() {
        recipePage = 0;
        refreshRecipes();
    }

    private static Component recipeLabel(MachineRecipe recipe) {
        var chemicalInputs = Stream.concat(recipe.chemicals().inputs().stream(), recipe.chemicals().perTick().stream())
                .toList();

        return tr(
                "recipe_items",
                resourceNames(recipe.inputs(), chemicalInputs),
                resourceNames(
                        recipe.outputs(),
                        Stream.concat(recipe.chemicals().outputs().stream(), recipe.chemicals().perTickOutputs().stream())
                                .toList()));
    }

    private static Component resourceNames(List<ItemAmount> items, List<ChemicalRequirement> chemicals) {
        var names = Stream.concat(
                items.stream().map(item -> item.displayStack().getHoverName()),
                chemicals.stream().map(FactoryThreadEditor::chemicalName)).toList();

        return names.isEmpty() ? tr("no_items") : ComponentUtils.formatList(names, name -> name);
    }

    private static Component chemicalName(ChemicalRequirement chemical) {
        return ChemicalDisplay.describe(new ChemicalStackData(chemical.chemical(), chemical.amount())).name();
    }

    private static List<String> recipeNames(MachineRecipe recipe) {
        var items = Stream.concat(recipe.inputs().stream(), recipe.outputs().stream())
                .map(item -> item.displayStack().getHoverName().getString());
        var fluids = Stream
                .of(
                        recipe.fluidInputRequirements(),
                        recipe.fluidOutputRequirements(),
                        recipe.fluidPerTickInputs(),
                        recipe.fluidPerTickOutputs())
                .flatMap(List::stream).map(row -> row.stack()).filter(fluid -> !fluid.isEmpty())
                .map(fluid -> fluid.getHoverName().getString());
        var chemicals = Stream.of(
                recipe.chemicals().inputs(),
                recipe.chemicals().outputs(),
                recipe.chemicals().perTick(),
                recipe.chemicals().perTickOutputs()).flatMap(List::stream).map(value -> chemicalName(value).getString());

        return Stream.of(items, fluids, chemicals).flatMap(stream -> stream).map(name -> name.toLowerCase(Locale.ROOT))
                .distinct().toList();
    }

    private void filterRecipes(String query) {
        if (query.isBlank()) {
            filteredRecipes = recipes;
        } else {
            var filter = nameSearch.query(query);
            filteredRecipes = recipes.stream().filter(holder -> recipeSearchNames.get(holder.id()).stream().anyMatch(filter))
                    .toList();
        }
        recipePage = Math.clamp(recipePage, 0, recipePages() - 1);
    }

    private int recipePages() {
        return Math.max(1, (filteredRecipes.size() + RECIPES_PER_PAGE - 1) / RECIPES_PER_PAGE);
    }

    private List<RecipeHolder<MachineRecipe>> currentRecipes() {
        int first = recipePage * RECIPES_PER_PAGE;
        return filteredRecipes.subList(first, Math.min(first + RECIPES_PER_PAGE, filteredRecipes.size()));
    }

    private ScreenRectangle recipeRow(int row) {
        return new ScreenRectangle(editor.left + 8, editor.top + 94 + row * 25, 252, 23);
    }

    private int parallelValue() {
        if (parallel.getValue().isEmpty()) {
            return Integer.MAX_VALUE;
        }
        int value = IntegerFields.read(parallel).orElse(-1);
        return value > 0 ? value : -1;
    }

    private static boolean busy(MachinePayloads.FactoryStatusThread thread) {
        return thread.duration() > 0 || thread.runId().getMostSignificantBits() != 0 || thread.runId().getLeastSignificantBits() != 0 || "RUNNING".equals(thread.state()) || "OUTPUT_PLANNING".equals(thread.reason()) || "UPGRADE_DATA_PENDING".equals(thread.reason());
    }

    private boolean canEdit(MachinePayloads.FactoryStatusThread thread) {
        return thread != null && screen.editable() && editor != null && editor.generation == menu.status().generation() && (pending == null || pending.delayed(Util.getMillis()));
    }

    private boolean canUnlock(MachinePayloads.FactoryStatusThread thread) {
        return canEdit(thread) && !busy(thread) && (thread.lockedRecipe() != null || invalidLockId(thread));
    }

    private static boolean invalidLockId(MachinePayloads.FactoryStatusThread thread) {
        return thread.reason().equals("LOCKED_RECIPE_INVALID_ID");
    }

    private boolean canApplyParallel(MachinePayloads.FactoryStatusThread thread) {
        int value = parallelValue();
        return canEdit(thread) && !busy(thread) && value > 0 && value != thread.parallelIntent();
    }

    private void sendAction(MachinePayloads.FactoryAction action, ResourceLocation recipe) {
        var thread = editedThread();
        if (!canEdit(thread) || action != MachinePayloads.FactoryAction.SET_ENABLED && busy(thread)) {
            return;
        }
        int requestedParallel = parallelValue();
        if (action == MachinePayloads.FactoryAction.SET_PARALLEL_LIMIT && (requestedParallel < 1 || requestedParallel == thread.parallelIntent())) {
            return;
        }
        if (action == MachinePayloads.FactoryAction.SET_LOCKED_RECIPE && !invalidLockId(thread) && Objects.equals(recipe, thread.lockedRecipe())) {
            return;
        }
        var request = menu.sendThreadAction(thread.threadId(), action, recipe, requestedParallel);
        if (request != null) {
            pending = new PendingAction(request, requestedParallel, Util.getMillis());
            parallel.active = false;
            editorMessage = Component.empty();
        }
    }

    void tick() {
        if (editor == null) {
            return;
        }
        var thread = editedThread();
        if (thread == null || !thread.machineId().equals(editor.machine)) {
            closeEditor();
            return;
        }
        if (editor.generation != menu.status().generation() || pending != null && pending.request().generation() != menu.status().generation()) {
            editor.generation = menu.status().generation();
            pending = null;
            editorMessage = tr("changed");
            parallel.setValue(parallelText(thread.parallelIntent()));
            refreshRecipes();
        } else if (pending != null) {
            var response = menu.result(pending.request());
            if (response != null) {
                if (pending.request().action() == MachinePayloads.FactoryAction.SET_PARALLEL_LIMIT && parallelValue() == pending.parallelValue()) {
                    parallel.setValue(parallelText(thread.parallelIntent()));
                }
                editorMessage = pending.message(Util.getMillis(), response);
                pending = null;
            }
        }
        if (pending == null && editor.lastIntent != thread.parallelIntent() && parallelValue() == editor.lastIntent) {
            parallel.setValue(parallelText(thread.parallelIntent()));
        }
        editor.lastIntent = thread.parallelIntent();
        parallel.active = canEdit(thread) && !busy(thread);
    }

    private boolean editorHit(double mouseX, double mouseY, int x, int y, int width, int height) {
        return mouseX >= editor.left + x && mouseX < editor.left + x + width && mouseY >= editor.top + y && mouseY < editor.top + y + height;
    }

    private void drawRecipeRowButton(GuiGraphics graphics, ScreenRectangle row, boolean selected, boolean idle, int mouseX, int mouseY) {
        var button = new ScreenRectangle(row.right() - 50, row.top() + 3, 46, 18);
        GuiButtons.Style.EDITOR.draw(
                graphics,
                font,
                button.left(),
                button.top(),
                button.width(),
                button.height(),
                tr(selected ? "selected" : "lock"),
                idle && !selected,
                button.containsPoint(mouseX, mouseY));
    }

    void renderEditor(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        var thread = editedThread();
        if (thread == null) {
            return;
        }
        boolean idle = canEdit(thread) && !busy(thread);
        parallel.active = idle;
        List<Component> tooltip = List.of();
        graphics.pose().pushPose();
        graphics.pose().translate(0, 0, 400);
        try {
            GuiTextures.blitNineSlice(graphics, EDITOR_BACKGROUND, editor.left, editor.top, EDITOR_WIDTH, EDITOR_HEIGHT);
            GuiPanelDraw.trimmedText(
                    graphics,
                    font,
                    tr("title", thread.threadId()),
                    editor.left + 8,
                    editor.top + 7,
                    EDITOR_WIDTH - editor.handle.reservedWidth() - 8,
                    FONT_COLOR);
            var lockedName = tr("unlocked");
            if (thread.reason().startsWith("LOCKED_RECIPE_")) {
                lockedName = ControllerStatusFormat.factoryThreadReason(thread.reason());
            } else if (thread.lockedRecipe() != null) {
                lockedName = recipeLabels.getOrDefault(
                        thread.lockedRecipe(),
                        Component.translatable("menu.mmcece.factory.reason.locked_recipe_missing"));
            }
            var locked = tr("locked", lockedName);
            GuiPanelDraw.trimmedText(graphics, font, locked, editor.left + 8, editor.top + UNLOCK_Y + 3, 174, FONT_COLOR);
            graphics.drawString(font, tr("parallel"), editor.left + 94, editor.top + 47, FONT_COLOR, false);
            parallel.render(graphics, mouseX, mouseY, partialTick);
            search.render(graphics, mouseX, mouseY, partialTick);
            var pageRecipes = currentRecipes();
            for (int row = 0; row < pageRecipes.size(); row++) {
                var recipe = pageRecipes.get(row);
                var label = recipeLabels.get(recipe.id());
                var bounds = recipeRow(row);
                boolean selected = recipe.id().equals(thread.lockedRecipe());
                graphics.fill(bounds.left(), bounds.top(), bounds.right(), bounds.bottom(), selected ? 0xFFD4E8D0 : 0xFFD5D5D5);
                var icon = recipe.value().outputs().isEmpty() ? ItemStack.EMPTY : recipe.value()
                        .getResultItem(minecraft.level.registryAccess());
                if (!icon.isEmpty()) {
                    graphics.renderItem(icon, bounds.left() + 3, bounds.top() + 3);
                }
                GuiPanelDraw.trimmedText(graphics, font, label, bounds.left() + 24, bounds.top() + 7, 169, FONT_COLOR);
                drawRecipeRowButton(graphics, bounds, selected, idle, mouseX, mouseY);
                if (bounds.containsPoint(mouseX, mouseY)) {
                    tooltip = List.of(label);
                }
            }
            if (filteredRecipes.isEmpty()) {
                graphics.drawString(font, tr("no_recipes"), editor.left + 12, editor.top + 106, FONT_COLOR, false);
            }
            var page = Component.literal((recipePage + 1) + " / " + recipePages());
            graphics.drawString(font, page, editor.left + 36, editor.top + 177, FONT_COLOR, false);
            editor.buttons.draw(graphics, font, editor.left, editor.top, mouseX, mouseY);
            Component message = pending == null ? editorMessage : pending.message(Util.getMillis(), null);
            if (message.getString().isEmpty()) {
                message = tr(busy(thread) ? "busy" : "hint");
            }
            GuiPanelDraw.trimmedText(
                    graphics,
                    font,
                    message,
                    editor.left + 8,
                    editor.top + 191,
                    250,
                    busy(thread) ? 0xFF8A2B20 : FONT_COLOR);
            if (editorHit(mouseX, mouseY, 8, UNLOCK_Y, 174, 16)) {
                tooltip = List.of(locked);
            } else if (editorHit(mouseX, mouseY, 94, 42, 166, 18)) {
                tooltip = List.of(
                        tr(
                                "parallel_current",
                                thread.parallelIntent() == Integer.MAX_VALUE ? tr("parallel_auto") : thread.parallelIntent(),
                                menu.status().allowance().limit(thread.parallelLimit(), thread.parallelIntent())),
                        thread.upgradeActive() ? tr("parallel_managed", thread.parallelLimit()) : tr("parallel_unmanaged"),
                        tr("parallel_help"));
            } else if (editorHit(mouseX, mouseY, 8, 190, 250, 11)) {
                tooltip = List.of(message);
            }
            editor.handle.render(graphics, mouseX, mouseY, partialTick);
        } finally {
            graphics.pose().popPose();
        }
        if (!tooltip.isEmpty()) {
            graphics.renderTooltip(font, tooltip, Optional.empty(), mouseX, mouseY);
        }
    }

    boolean input(UiEvent event) {
        return switch (event.kind()) {
            case PRESS -> mouseClicked(event.x(), event.y(), event.code());
            case RELEASE -> mouseReleased(event.x(), event.y(), event.code());
            case DRAG -> mouseDragged(event.x(), event.y(), event.code(), event.dx(), event.dy());
            case SCROLL -> mouseScrolled(event.x(), event.y(), event.dx(), event.dy());
            case KEY_PRESS -> keyPressed(event.code(), event.scanCode(), event.modifiers());
            case KEY_RELEASE -> true;
            case CHAR -> charTyped((char) event.code(), event.modifiers());
        };
    }

    private boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (editor != null) {
            if (!editor.handle.isHeld() && editorHit(mouseX, mouseY, 8, 94, 252, 73) && scrollY != 0) {
                recipePage = Math.clamp(recipePage + (scrollY > 0 ? -1 : 1), 0, recipePages() - 1);
            }
            return true;
        }
        return false;
    }

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (editor != null) {
            if (!editorHit(mouseX, mouseY, 0, 0, EDITOR_WIDTH, EDITOR_HEIGHT)) {
                if (button == 0) {
                    closeEditor();
                }
                return true;
            }
            if (button != 0) {
                return true;
            }
            if (editor.handle.mouseClicked(mouseX, mouseY, button)) {
                screen.setFocused(null);
            } else if (search.isMouseOver(mouseX, mouseY)) {
                search.mouseClicked(mouseX, mouseY, button);
                screen.setFocused(search);
                screen.setDragging(true);
            } else if (parallel.isMouseOver(mouseX, mouseY)) {
                parallel.mouseClicked(mouseX, mouseY, button);
                screen.setFocused(parallel);
                screen.setDragging(true);
            } else {
                screen.setFocused(null);
                if (editor.buttons.click(editor.left, editor.top, mouseX, mouseY)) {
                    return true;
                }
                var pageRecipes = currentRecipes();
                for (int row = 0; row < pageRecipes.size(); row++) {
                    if (recipeRow(row).containsPoint(Mth.floor(mouseX), Mth.floor(mouseY))) {
                        sendAction(MachinePayloads.FactoryAction.SET_LOCKED_RECIPE, pageRecipes.get(row).id());
                        break;
                    }
                }
            }
            return true;
        }
        return false;
    }

    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (editor != null) {
            if (!editor.handle.mouseDragged(mouseX, mouseY, button, dragX, dragY) && screen.getFocused() instanceof EditBox edit) {
                edit.mouseDragged(mouseX, mouseY, button, dragX, dragY);
            }
            return true;
        }
        return false;
    }

    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (editor != null) {
            screen.setDragging(false);
            if (!editor.handle.mouseReleased(mouseX, mouseY, button) && screen.getFocused() instanceof EditBox edit) {
                edit.mouseReleased(mouseX, mouseY, button);
            }
            return true;
        }
        return false;
    }

    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (editor == null) {
            return false;
        }
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            closeEditor();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_TAB) {
            screen.setFocused(screen.getFocused() == search && parallel.active ? parallel : search);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            if (screen.getFocused() == parallel) {
                sendAction(MachinePayloads.FactoryAction.SET_PARALLEL_LIMIT, null);
            } else {
                restartSearch();
            }
            return true;
        }
        if (screen.getFocused() instanceof EditBox edit) {
            edit.keyPressed(keyCode, scanCode, modifiers);
        }
        // Do not forward inventory/hotbar shortcuts through the modal editor.
        return true;
    }

    boolean charTyped(char codePoint, int modifiers) {
        return screen.getFocused() instanceof EditBox edit && edit.charTyped(codePoint, modifiers);
    }
}
