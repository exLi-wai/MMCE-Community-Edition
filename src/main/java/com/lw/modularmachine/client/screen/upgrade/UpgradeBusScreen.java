package com.lw.modularmachine.client.screen.upgrade;

import com.lw.modularmachine.api.upgrade.UpgradeRatio.Display;
import com.lw.modularmachine.client.screen.LegacyGuiScrollbar;
import com.lw.modularmachine.client.screen.MachineContainerScreen;
import com.lw.modularmachine.menu.upgrade.UpgradeBusMenu;
import com.lw.modularmachine.network.upgrade.UpgradeBusPayloads;
import com.lw.modularmachine.network.upgrade.UpgradeBusPayloads.EntryView;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

public final class UpgradeBusScreen extends MachineContainerScreen<UpgradeBusMenu> {

    private static final int FONT_COLOR = 0xFFFFFF;
    private static final int DESCRIPTION_X = 92;
    private static final int DESCRIPTION_Y = 23;
    private static final int DESCRIPTION_WIDTH = 89;
    private static final int DESCRIPTION_LINE_HEIGHT = 10;
    private static final int MAX_DESCRIPTION_LINES = 15;
    private static final int SCROLLBAR_X = 156;
    private static final int SCROLLBAR_Y = 17;
    private static final int SCROLLBAR_HEIGHT = 106;
    private static final ResourceLocation TEXTURE = ResourceLocation
            .fromNamespaceAndPath("mmcece", "textures/gui/guiupgradebus.png");
    private final LegacyGuiScrollbar scrollbar = new LegacyGuiScrollbar();
    private final Map<Integer, Component> fullEffects = new HashMap<>();
    private UpgradeBusPayloads.Status cachedStatus;
    private Language cachedLanguage;
    private List<FormattedCharSequence> cachedDescription = List.of();

    public UpgradeBusScreen(UpgradeBusMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, TEXTURE, 213);
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        super.renderBg(graphics, partialTick, mouseX, mouseY);
        scrollbar.position(leftPos + SCROLLBAR_X, topPos + SCROLLBAR_Y).height(SCROLLBAR_HEIGHT)
                .range(0, Math.max(0, descriptionLines().size() - MAX_DESCRIPTION_LINES), 1).draw(graphics);
    }

    @Override
    protected void drawPanelContents(GuiGraphics graphics, GuiPanelDraw panel) {
        for (int slot = 0; slot < menu.upgradeSlots(); slot++) {
            int x = 7 + slot % 3 * 18;
            int y = 16 + slot / 3 * 18;
            panel.region(TEXTURE, x, y, 7, 130, 18, 18, 256, 256);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawString(font, Component.translatable("menu.mmcece.upgrade_bus.title"), 7, 5, FONT_COLOR, true);
        var lines = descriptionLines();
        int maxScroll = Math.max(0, lines.size() - MAX_DESCRIPTION_LINES);
        int scroll = Math.min(scrollbar.current(), maxScroll);
        GuiPanelDraw.scaled(graphics, .72F, () -> {
            int y = DESCRIPTION_Y;
            for (int index = scroll; index < Math.min(lines.size(), scroll + MAX_DESCRIPTION_LINES); index++) {
                graphics.drawString(font, lines.get(index), DESCRIPTION_X, y, FONT_COLOR, true);
                y += DESCRIPTION_LINE_HEIGHT;
            }
        });
    }

    private List<FormattedCharSequence> descriptionLines() {
        var status = menu.status();
        if (status == null) {
            return List.of();
        }
        var language = Language.getInstance();
        if (status == cachedStatus && language == cachedLanguage) {
            return cachedDescription;
        }
        fullEffects.clear();
        var result = new ArrayList<FormattedCharSequence>();
        int textWidth = (int) (DESCRIPTION_WIDTH / .72F);
        Consumer<Component> append = line -> result.addAll(font.split(line, textWidth));
        if (!status.bindings().isEmpty()) {
            append.accept(Component.translatable("menu.mmcece.upgrade_bus.bound_count", status.bindings().size()));
            for (var binding : status.bindings()) {
                var position = binding.controller();
                append.accept(
                        Component.translatable(
                                "menu.mmcece.upgrade_bus.bound_machine",
                                binding.machine().toString(),
                                position.getX(),
                                position.getY(),
                                position.getZ()));
                if (!binding.active() && binding.valid()) {
                    append.accept(Component.translatable("menu.mmcece.upgrade_bus.inactive"));
                }
                appendDescription(
                        result,
                        append,
                        binding.valid(),
                        binding.machine(),
                        binding.entries(),
                        binding.incompatible(),
                        binding.conflictCount(),
                        binding.conflicts());
            }
        } else {
            appendDescription(
                    result,
                    append,
                    status.valid(),
                    status.machine(),
                    status.entries(),
                    status.incompatible(),
                    status.conflictCount(),
                    status.conflicts());
        }
        for (var line : status.descriptions()) {
            append.accept(Component.translatable(line));
        }
        cachedDescription = List.copyOf(result);
        cachedStatus = status;
        cachedLanguage = language;

        return cachedDescription;
    }

    private void appendDescription(List<FormattedCharSequence> lines, Consumer<Component> append, boolean valid, ResourceLocation machine, List<EntryView> entries, List<ResourceLocation> incompatible, int conflictCount, List<ResourceLocation> conflicts) {
        if (conflictCount > 0) {
            append.accept(Component.translatable("menu.mmcece.upgrade_bus.conflicts", conflictCount));
            for (var id : conflicts) {
                append.accept(Component.literal(id.toString()));
            }
            return;
        }
        if (!valid) {
            append.accept(Component.translatable("menu.mmcece.upgrade_bus.invalid"));
            return;
        }
        if (!incompatible.isEmpty()) {
            var reason = machine == null ? Component.translatable("menu.mmcece.upgrade_bus.unbound_filters") : Component
                    .translatable("menu.mmcece.upgrade_bus.incompatible", machine.toString());
            append.accept(reason);
            for (var id : incompatible) {
                append.accept(Component.literal(id.toString()));
            }
        }
        for (var entry : entries) {
            append.accept(Component.literal(entry.id().toString()));
            int start = lines.size();
            var full = effect(entry, false);
            var shown = effect(entry, true);
            append.accept(shown);
            if (!full.equals(shown)) {
                for (int line = start; line < lines.size(); line++) {
                    fullEffects.put(line, full);
                }
            }
        }
    }

    private Component effect(EntryView entry, boolean compact) {
        return Component.translatable(
                "menu.mmcece.upgrade_bus.entry_effect",
                entry.parallelAdd(),
                format(entry.speed(), compact),
                format(entry.energy(), compact),
                format(entry.fluid(), compact));
    }

    private String format(Display ratio, boolean compact) {
        String value = ratio.toString();
        return compact && font.width(value + "×") > (int) (DESCRIPTION_WIDTH / .72F) ? ratio.compact() : value;
    }

    @Override
    protected void renderTooltip(GuiGraphics graphics, int mouseX, int mouseY) {
        super.renderTooltip(graphics, mouseX, mouseY);
        double x = (mouseX - leftPos) / .72 - DESCRIPTION_X;
        double y = (mouseY - topPos) / .72 - DESCRIPTION_Y;
        if (menu.status() == null || x < 0 || x >= DESCRIPTION_WIDTH / .72 || y < 0 || y >= MAX_DESCRIPTION_LINES * DESCRIPTION_LINE_HEIGHT) {
            return;
        }
        int scroll = Math.min(scrollbar.current(), Math.max(0, cachedDescription.size() - MAX_DESCRIPTION_LINES));
        var full = fullEffects.get(scroll + (int) (y / DESCRIPTION_LINE_HEIGHT));
        if (full != null) {
            graphics.renderTooltip(font, font.split(full, Math.min(260, width - 16)), mouseX, mouseY);
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int maxScroll = Math.max(0, descriptionLines().size() - MAX_DESCRIPTION_LINES);
        if (maxScroll == 0 || scrollY == 0) {
            return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
        }
        scrollbar.wheel(scrollY > 0 ? 1 : -1);

        return true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        scrollbar.click(mouseX, mouseY);
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (button == 0) {
            scrollbar.click(mouseX, mouseY);
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }
}
