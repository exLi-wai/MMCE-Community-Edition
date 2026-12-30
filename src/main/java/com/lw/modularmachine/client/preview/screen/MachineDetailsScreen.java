package com.lw.modularmachine.client.preview.screen;

import com.lw.modularmachine.client.preview.model.ClientMachineCatalog;
import com.lw.modularmachine.util.minecraft.registry.RegisteredMachineItems;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Objects;
import java.util.Optional;

/** Shared machine detail viewer for blueprints, JEI and EMI. */
public final class MachineDetailsScreen extends StructurePreviewScreen {

    private static final ResourceLocation HIGHLIGHT_ON = ResourceLocation
            .fromNamespaceAndPath("mmcece", "textures/gui/highlight_block.png");
    private static final ResourceLocation HIGHLIGHT_OFF = ResourceLocation
            .fromNamespaceAndPath("mmcece", "textures/gui/highlight_block_off.png");
    private final ResourceLocation machineId;
    private ClientMachineCatalog.Machine machine;
    private int modifierIndex;
    private boolean highlightReplacements;

    public MachineDetailsScreen(ClientMachineCatalog.Machine machine) {
        this(machine.id());
    }

    public MachineDetailsScreen(ResourceLocation machineId) {
        this(machineId, ClientMachineCatalog.machines().get(machineId));
    }

    private MachineDetailsScreen(ResourceLocation machineId, ClientMachineCatalog.Machine machine) {
        super(detailsTitle(machineId));
        this.machineId = Objects.requireNonNull(machineId);
        this.machine = machine;
        if (machine != null) {
            setMachinePreview(machine);
        }
    }

    private static Component detailsTitle(ResourceLocation machineId) {
        return Component
                .translatable("jei.mmcece.details.title", Component.translatable(ClientMachineCatalog.translation(machineId)));
    }

    @Override
    protected Component headerTitle() {
        var name = detailsTitle(machineId);
        if (machine == null || machine.prefix().isEmpty()) {
            return name;
        }

        return Component.translatable(machine.prefix()).append(" ").append(name);
    }

    @Override
    protected ItemStack headerIcon() {
        var icon = RegisteredMachineItems.controller(machineId);

        return icon.isEmpty() ? RegisteredMachineItems.factory(machineId) : icon;
    }

    private boolean hasHeaderModifier() {
        return machine != null && !machine.modifiers().isEmpty();
    }

    @Override
    protected int headerControlsLeft(StructurePreviewPanel panel) {
        if (hasHeaderModifier()) {
            return panel.modifierIcon(showingStructure()).left();
        }
        return showingStructure() ? panel.highlightButton().left() : panel.settingsButton().left();
    }

    @Override
    protected boolean highlightReplacements() {
        return highlightReplacements;
    }

    private boolean refreshMachine() {
        if (minecraft.level == null) {
            onClose();
            return false;
        }
        var current = ClientMachineCatalog.machines().get(machineId);
        if (current == null && (machine != null || ClientMachineCatalog.hasPublishedGeneration())) {
            onClose();
            return false;
        }
        if (current != machine) {
            machine = current;
            setMachinePreview(machine);
        }
        return true;
    }

    /** Before the screen is rendered, never from inside its widget traversal. */
    public void receivePreview() {
        if (refreshMachine()) {
            receiveCatalogScene();
        }
    }

    @Override
    public void tick() {
        if (refreshMachine()) {
            super.tick();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        var panel = StructurePreviewPanel.forScreen(width, height);
        if (showingStructure()) {
            var button = panel.highlightButton();
            ResourceLocation texture;
            String tooltip;
            if (highlightReplacements) {
                texture = HIGHLIGHT_ON;
                tooltip = "details.hide_replacements";
            } else {
                texture = HIGHLIGHT_OFF;
                tooltip = "details.highlight_replacements";
            }
            drawHeaderButton(graphics, button, texture, tooltip, mouseX, mouseY);
        }
        if (!hasHeaderModifier()) {
            return;
        }
        modifierIndex = Math.floorMod(modifierIndex, machine.modifiers().size());
        var modifier = machine.modifiers().get(modifierIndex);
        var stack = modifier.display().stack();
        if (stack.isEmpty()) {
            stack = new ItemStack(Items.BOOK);
        }
        var icon = panel.modifierIcon(showingStructure());
        graphics.renderItem(stack, icon.left(), icon.top());
        if (icon.containsPoint(mouseX, mouseY)) {
            var text = new ArrayList<Component>();
            String name = modifier.display().name();
            text.add(Component.translatable(name.isEmpty() ? modifier.id() : name));
            if (!modifier.display().description().isEmpty()) {
                text.add(Component.translatable(modifier.display().description()));
            }
            text.addAll(Screen.getTooltipFromItem(minecraft, stack));
            text.add(Component.literal((modifierIndex + 1) + " / " + machine.modifiers().size()));
            text.add(Component.translatable("jei.mmcece.modifier_cycle"));
            graphics.renderTooltip(font, text, Optional.empty(), mouseX, mouseY);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        var panel = StructurePreviewPanel.forScreen(width, height);
        int x = (int) Math.floor(mouseX);
        int y = (int) Math.floor(mouseY);
        if (button == 0 && showingStructure() && panel.highlightButton().containsPoint(x, y)) {
            highlightReplacements = !highlightReplacements;
            return true;
        }
        if (hasHeaderModifier() && (button == 0 || button == 1) && panel.modifierIcon(showingStructure()).containsPoint(x, y)) {
            modifierIndex = Math.floorMod(modifierIndex + (button == 0 ? 1 : -1), machine.modifiers().size());
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }
}
