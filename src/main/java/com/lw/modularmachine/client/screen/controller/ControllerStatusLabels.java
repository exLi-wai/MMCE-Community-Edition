package com.lw.modularmachine.client.screen.controller;

import com.lw.modularmachine.item.MachineBlueprintItem;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.util.minecraft.text.ControllerStatusFormat;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/** Shared original-style labels for the controller status panels. */
final class ControllerStatusLabels {

    static final int TEXT_WIDTH = 187;
    static final float SCALE = .72F;
    private static final int BLUEPRINT_SLOT = 36;
    private static final String STATE = "menu.mmcece.controller.state.";

    private ControllerStatusLabels() {}

    static void drawWaiting(GuiGraphics graphics, Font font, AbstractContainerMenu menu, int x, int y) {
        y = drawBlueprint(graphics, font, menu, x, y, false);
        drawParagraph(graphics, font, x, y, tr("menu.mmcece.controller.status_waiting"));
    }

    static int drawStatus(GuiGraphics graphics, Font font, AbstractContainerMenu menu, int x, int y, String structure, ResourceLocation machineId, Component state) {
        y = drawBlueprint(graphics, font, menu, x, y, "CONFIRMED".equals(structure));
        y = drawParagraph(graphics, font, x, y, structureLine(structure, machineId));
        return drawParagraph(graphics, font, x, y, Component.translatable("menu.mmcece.controller.status", state));
    }

    private static int drawBlueprint(GuiGraphics graphics, Font font, AbstractContainerMenu menu, int x, int y, boolean formed) {
        Component blueprint = blueprintName(menu);
        if (formed && blueprint == null) {
            return y;
        }

        return drawParagraph(graphics, font, x, y, blueprintLine(blueprint));
    }

    /**
     * Returns the top of the next paragraph, including the original five-pixel gap.
     */
    static int drawParagraph(GuiGraphics graphics, Font font, int x, int y, Component text) {
        for (var line : font.split(text, TEXT_WIDTH)) {
            graphics.drawString(font, line, x, y, 0xFFFFFF, true);
            y += 10;
        }
        return y + 5;
    }

    /** Blueprint machine name, or null when the blueprint slot is empty. */
    static Component blueprintName(AbstractContainerMenu menu) {
        if (menu == null || menu.slots.size() <= BLUEPRINT_SLOT) {
            return null;
        }
        ItemStack stack = menu.slots.get(BLUEPRINT_SLOT).getItem();
        return stack.getItem() instanceof MachineBlueprintItem item ? item.machineName() : null;
    }

    static Component blueprintLine(Component blueprintName) {
        Component name = blueprintName == null ? none() : blueprintName;

        return Component.translatable("menu.mmcece.controller.blueprint", name);
    }

    static Component structureLine(String state, ResourceLocation machineId) {
        boolean confirmed = "CONFIRMED".equals(state) && machineId != null;
        Component name = confirmed ? machine(machineId) : none();
        return Component.translatable("menu.mmcece.controller.structure", name);
    }

    static Component progressLine(int progressTicks, int durationTicks) {
        return Component.translatable(
                "menu.mmcece.controller.progress",
                ControllerStatusFormat.progressPercent(progressTicks, durationTicks));
    }

    static Component state(MachinePayloads.ControllerStatusPayload status) {
        if (!"CONFIRMED".equals(status.structureState())) {
            return unconfirmedStructure(status.structureState());
        }
        return ControllerStatusFormat.menuRecipeStatus(status.recipeStatus(), !status.recipeId().isEmpty());
    }

    static Component factoryState(MachinePayloads.FactoryStatusPayload status, List<MachinePayloads.FactoryStatusThread> threads) {
        if (!"CONFIRMED".equals(status.structureState())) {
            return unconfirmedStructure(status.structureState());
        }
        if (!status.persistentStateValid()) {
            return tr(STATE + "opaque");
        }
        if (status.signalPaused()) {
            return tr(STATE + "paused");
        }
        if (threads.stream().anyMatch(thread -> "RUNNING".equals(thread.state()))) {
            return tr(STATE + "crafting");
        }
        for (var thread : threads) {
            if (!"IDLE".equals(thread.state()) && !"NONE".equals(thread.reason())) {
                return ControllerStatusFormat.factoryThreadReason(thread.reason());
            }
        }
        if (threads.stream().anyMatch(thread -> !"IDLE".equals(thread.state()))) {
            return tr(STATE + "waiting");
        }
        return tr(STATE + "idle");
    }

    /** Original-style "Avg: xµs/t (Search: yms)" line. */
    static Component performance(int averageTickMicros, int averageSearchMicros) {
        return Component.translatable(
                "menu.mmcece.controller.performance",
                averageTickMicros,
                ControllerStatusFormat.searchMilliseconds(averageSearchMicros));
    }

    /** Draws the average line and a second green WorkMode line. */
    static void drawPerformance(GuiGraphics graphics, Font font, int x, int y, int averageTickMicros, int averageSearchMicros) {
        Component performance = performance(averageTickMicros, averageSearchMicros);
        Component prefix = Component.literal("WorkMode: ");
        graphics.drawString(font, performance, x, y, 0xFFFFFF, true);
        graphics.drawString(font, prefix, x, y + 10, 0xFFFFFF, true);
        graphics.drawString(
                font,
                Component.literal(StructureService.workMode()),
                x + font.width(prefix.getString()),
                y + 10,
                0x55FF55,
                true);
    }

    private static Component none() {
        return tr("menu.mmcece.controller.none");
    }

    private static Component unconfirmedStructure(String state) {
        return tr(STATE + ("PENDING".equals(state) ? "pending" : "missing_structure"));
    }

    private static Component machine(ResourceLocation id) {
        return Component.translatableWithFallback(DedicatedControllerCatalog.translation(id), id.getPath());
    }

    private static Component tr(String key) {
        return Component.translatable(key);
    }
}
