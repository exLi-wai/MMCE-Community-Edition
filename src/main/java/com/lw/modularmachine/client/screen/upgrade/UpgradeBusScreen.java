package com.lw.modularmachine.client.screen.upgrade;

import com.lw.modularmachine.api.upgrade.UpgradeRatio.Display;
import com.lw.modularmachine.client.screen.AuxiliaryScreen;
import com.lw.modularmachine.client.screen.LegacyGuiScrollbar;
import com.lw.modularmachine.client.screen.SlotGrid;
import com.lw.modularmachine.client.ui.ContainerUiAssembler;
import com.lw.modularmachine.client.ui.CustomDrawElement;
import com.lw.modularmachine.client.ui.TextureRegionElement;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiEvent;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.client.ui.UiRenderContext;
import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.UiBindingValue;
import com.lw.modularmachine.menu.upgrade.UpgradeBusMenu;
import com.lw.modularmachine.network.upgrade.UpgradeBusPayloads;
import com.lw.modularmachine.network.upgrade.UpgradeBusPayloads.EntryView;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;
import com.lw.modularmachine.util.client.gui.GuiTextures;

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
import java.util.Set;
import java.util.function.Consumer;

public final class UpgradeBusScreen extends AuxiliaryScreen<UpgradeBusMenu> {

    private static final int FONT_COLOR = 0xFFFFFF;
    private static final int DESCRIPTION_X = 92;
    private static final int DESCRIPTION_Y = 23;
    private static final int DESCRIPTION_WIDTH = 89;
    private static final int DESCRIPTION_LINE_HEIGHT = 10;
    private static final int MAX_DESCRIPTION_LINES = 15;
    private static final UiBounds DETAILS = new UiBounds(66, 16, DESCRIPTION_WIDTH, 108);
    private static final UiBounds SCROLLBAR = new UiBounds(156, 17, 12, 106);
    private static final ResourceLocation TEXTURE = ResourceLocation
            .fromNamespaceAndPath("mmcece", "textures/gui/guiupgradebus.png");
    private final LegacyGuiScrollbar scrollbar = new LegacyGuiScrollbar();
    private final Map<Integer, Component> fullEffects = new HashMap<>();
    private UpgradeBusPayloads.Status cachedStatus;
    private Language cachedLanguage;
    private List<FormattedCharSequence> cachedDescription = List.of();

    public UpgradeBusScreen(UpgradeBusMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, TEXTURE, 213, UpgradeBusMenu.DEFAULT_TEMPLATE);
    }

    @Override
    protected Set<String> controls() {
        return Set.of("upgrade.slots", "title", "details", "scrollbar");
    }

    @Override
    protected UiBindingValue binding(String key) {
        var status = menu.status();
        return switch (key) {
            case "upgrade.ready" -> new UiBindingValue.BooleanValue(status != null);
            case "upgrade.slot_count" -> new UiBindingValue.LongValue(menu.upgradeSlots());
            case "upgrade.writable_count" -> new UiBindingValue.LongValue(menu.writableSlots());
            case "upgrade.installed_count" -> new UiBindingValue.LongValue(installedCount());
            case "upgrade.bound_count", "upgrade.valid" -> {
                if (status == null) {
                    yield UiBindingValue.EMPTY;
                }
                if ("upgrade.bound_count".equals(key)) {
                    yield new UiBindingValue.LongValue(status.bindings().size());
                }
                yield new UiBindingValue.BooleanValue(status.valid());
            }
            case "upgrade.scroll" -> new UiBindingValue.LongValue(scrollbar.current());
            default -> UiBindingValue.EMPTY;
        };
    }

    private int installedCount() {
        int count = 0;
        for (int slot = 0; slot < menu.upgradeSlots(); slot++) {
            if (menu.slots.get(slot).hasItem()) {
                count++;
            }
        }
        return count;
    }

    @Override
    protected Map<String, Action> actions() {
        return Map.of(
                "upgrade.scroll_up", new Action(() -> maxScroll() > 0 && scrollbar.current() > 0, () -> scroll(1)),
                "upgrade.scroll_down", new Action(() -> scrollbar.current() < maxScroll(), () -> scroll(-1)));
    }

    private int maxScroll() {
        return Math.max(0, descriptionLines().size() - MAX_DESCRIPTION_LINES);
    }

    private void scroll(int delta) {
        scrollbar.range(0, maxScroll(), 1).wheel(delta);
    }

    @Override
    protected void mount(ContainerUiAssembler ui, SlotPlan plan, Map<String, Action> actions) {
        var grid = SlotGrid.forCount(3, menu.upgradeSlots());
        var slots = new UiBounds(7, 16, grid.width(), grid.height());
        ui.grid("upgrade.slots", slots, plan, 0, grid.columns());
        if (ui.builtIn()) {
            var atlas = new GuiTextures.Atlas(TEXTURE, 256, 256);
            for (int slot = 0; slot < menu.upgradeSlots(); slot++) {
                var frame = grid.frameBounds(slot);
                var cell = new UiBounds(slots.x() + frame.left(), slots.y() + frame.top(), frame.width(), frame.height());
                ui.panel().add(new TextureRegionElement(UiLayer.BEHIND_SLOTS, cell, atlas, 7, 130));
            }
        }
        ui.draw("title", new UiBounds(7, 5, 162, 10), UiLayer.FOREGROUND,
                c -> c.graphics().drawString(font, Component.translatable("menu.mmcece.upgrade_bus.title"), 0, 0, FONT_COLOR, true));
        var details = ui.place("details", DETAILS);
        var track = ui.place("scrollbar", SCROLLBAR);
        if (details.width() < DETAILS.width() || details.height() < DETAILS.height() || track.width() < 12 || track.height() < 15) {
            throw new IllegalArgumentException("Upgrade details require 15 lines and a 12x15 scrollbar thumb");
        }
        var rule = ui.rule("details");
        var window = ui.panel().bounds();
        var screen = new UiBounds(-window.x(), -window.y(), width, height);
        mountWheel(ui, rule.visible(), this::maxScroll, this::scroll);
        ui.panel().add(new CustomDrawElement(rule.layerOr(UiLayer.FOREGROUND), details, c -> {
            // Preserve the original fractional origin after scaling, also when the template moves the text.
            c.graphics().pose().translate(-DETAILS.x(), -DETAILS.y(), 0);
            drawDetails(c.graphics());
        }).visibleWhen(rule.visible()));
        ui.panel().add(new CustomDrawElement(UiLayer.OVERLAY, details, this::drawEffectTooltip).visibleWhen(rule.visible()));
        ui.draw("scrollbar", SCROLLBAR, UiLayer.BEHIND_SLOTS,
                c -> scrollbar.height(track.height()).range(0, maxScroll(), 1).draw(c.graphics()));
        // Retain the legacy inclusive right/bottom edges and pass clicks through to vanilla.
        ui.panel().add(new CustomDrawElement(UiLayer.BEHIND_SLOTS, screen, c -> {}, (event, source, host) -> {
            if (event.kind() == UiEvent.Kind.PRESS || event.kind() == UiEvent.Kind.DRAG && event.code() == 0) {
                scrollbar.height(track.height()).range(0, maxScroll(), 1)
                        .clickLegacy(event.x() - window.x() - track.x(), event.y() - window.y() - track.y());
            }
            return false;
        }).visibleWhen(ui.rule("scrollbar").visible()));
    }

    @Override
    protected void installed(ContainerUiAssembler ui) {
        cachedStatus = null;
    }

    private void drawDetails(GuiGraphics graphics) {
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
            if (machine == null) {
                append.accept(Component.translatable("menu.mmcece.upgrade_bus.unbound_filters"));
            } else {
                append.accept(Component.translatable("menu.mmcece.upgrade_bus.incompatible", machine.toString()));
            }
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
        if (compact && font.width(value + "×") > (int) (DESCRIPTION_WIDTH / .72F)) {
            return ratio.compact();
        }

        return value;
    }

    private void drawEffectTooltip(UiRenderContext context) {
        double x = (context.mouseX() + DETAILS.x()) / .72 - DESCRIPTION_X;
        double y = (context.mouseY() + DETAILS.y()) / .72 - DESCRIPTION_Y;
        if (menu.status() == null || x < 0 || x >= DESCRIPTION_WIDTH / .72 || y < 0 || y >= MAX_DESCRIPTION_LINES * DESCRIPTION_LINE_HEIGHT) {
            return;
        }
        int scroll = Math.min(scrollbar.current(), Math.max(0, cachedDescription.size() - MAX_DESCRIPTION_LINES));
        var full = fullEffects.get(scroll + (int) (y / DESCRIPTION_LINE_HEIGHT));
        if (full != null) {
            var area = context.bounds();
            context.graphics().pose().translate(-area.x(), -area.y(), 0);
            context.graphics().renderTooltip(font, font.split(full, Math.min(260, width - 16)),
                    context.mouseX() + area.x(), context.mouseY() + area.y());
        }
    }
}
