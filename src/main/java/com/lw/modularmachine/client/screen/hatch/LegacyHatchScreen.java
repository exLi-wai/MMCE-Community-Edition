package com.lw.modularmachine.client.screen.hatch;

import com.lw.modularmachine.client.screen.AuxiliaryScreen;
import com.lw.modularmachine.client.screen.SlotGrid;
import com.lw.modularmachine.client.ui.ContainerUiAssembler;
import com.lw.modularmachine.client.ui.CustomDrawElement;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.client.ui.UiRenderContext;
import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.client.ui.template.UiTemplateLoader;
import com.lw.modularmachine.integration.pneumaticcraft.CompressedAirGauge;
import com.lw.modularmachine.menu.hatch.LegacyHatchMenu;
import com.lw.modularmachine.menu.hatch.LegacyHatchMenu.Kind;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.UiBindingValue;
import com.lw.modularmachine.util.Mods;
import com.lw.modularmachine.util.client.gui.GuiTextures.SlotFrame;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;

import java.text.NumberFormat;
import java.util.Map;
import java.util.Set;

/** The three vanilla data-slot replicas have distinct controls and no template-writable state. */
public final class LegacyHatchScreen extends AuxiliaryScreen<LegacyHatchMenu> {

    private static final int LABEL = 0x404040;
    private static final ResourceLocation TINY = ResourceLocation
            .fromNamespaceAndPath("mmcece", "textures/gui/inventory_tiny.png");
    private static final ResourceLocation STARLIGHT = ResourceLocation
            .fromNamespaceAndPath("mmcece", "textures/gui/gui_starlightinputhatch.png");
    private final ResourceLocation blockId;

    public LegacyHatchScreen(LegacyHatchMenu menu, Inventory inventory, Component title) {
        super(
                menu,
                inventory,
                title,
                menu.kind() == Kind.STARLIGHT ? STARLIGHT : TINY,
                166,
                LegacyHatchMenu.DEFAULT_TEMPLATE);
        blockId = menu.kind().blockId(title);
        inventoryLabelY = 73;
    }

    @Override
    protected UiTemplateLoader.Targets targets() {
        return UiTemplateLoader.INSTANCE.prefer(blockId, super.targets());
    }

    @Override
    protected Set<String> controls() {
        return switch (menu.kind()) {
            case LIFE_ESSENCE -> Set.of("title", "legacy.slots", "stock", "inventory_label");
            case COMPRESSED_AIR -> Set.of("title", "legacy.slots", "upgrades", "pressure");
            case STARLIGHT -> Set.of("title", "sky", "unattuned", "attuned", "gauge");
        };
    }

    @Override
    protected UiBindingValue binding(String key) {
        return switch (key) {
            case "legacy.kind" -> new UiBindingValue.TextValue(menu.kind().name());
            case "legacy.amount" -> new UiBindingValue.LongValue(menu.value(0));
            case "legacy.capacity" -> new UiBindingValue.LongValue(menu.value(1));
            case "legacy.ratio" -> new UiBindingValue.DoubleValue(Math.clamp(ratio(), 0, 1));
            case "legacy.pressure" -> {
                if (menu.kind() != Kind.COMPRESSED_AIR) {
                    yield UiBindingValue.EMPTY;
                }
                yield new UiBindingValue.DoubleValue(ratio());
            }
            case "legacy.sky", "legacy.unattuned", "legacy.attuned" -> {
                if (menu.kind() != Kind.STARLIGHT) {
                    yield UiBindingValue.EMPTY;
                }
                yield new UiBindingValue.LongValue(starlight(key.substring("legacy.".length())));
            }
            default -> UiBindingValue.EMPTY;
        };
    }

    private double ratio() {
        return menu.value(1) > 0 ? (double) menu.value(0) / menu.value(1) : 0;
    }

    @Override
    protected void mount(ContainerUiAssembler ui, SlotPlan plan, Map<String, Action> actions) {
        int width = ui.panel().bounds().width();
        ui.draw("title", new UiBounds(0, 6, width, 10), UiLayer.FOREGROUND, c -> {
            String label = font.plainSubstrByWidth(title.getString(), Math.max(0, c.bounds().width() - 12));
            c.graphics().drawString(font, label, (c.bounds().width() - font.width(label)) / 2, 0, LABEL, false);
        });
        var kind = menu.kind();
        if (kind.machineSlots() > 0) {
            var slots = new SlotGrid(kind.slotX(0), kind.slotY(), kind.machineSlots(), 1);
            var first = slots.frameBounds(0);
            ui.grid("legacy.slots", new UiBounds(first.left(), first.top(), slots.width(), slots.height()), plan, 0, slots.columns());
        }
        switch (kind) {
            case LIFE_ESSENCE -> {
                ui.draw("stock", new UiBounds(0, 53, width, 10), UiLayer.FOREGROUND, c -> {
                    var stock = Component.translatable("message.mmcece.life_essence.stock", menu.value(0), menu.value(1));
                    c.graphics().drawString(font, stock, (c.bounds().width() - font.width(stock)) / 2, 0, LABEL, false);
                });
                ui.draw("inventory_label", new UiBounds(inventoryLabelX, inventoryLabelY, 160, 10), UiLayer.FOREGROUND,
                        c -> c.graphics().drawString(font, playerInventoryTitle, 0, 0, LABEL, false));
            }
            case COMPRESSED_AIR -> mountAir(ui);
            case STARLIGHT -> mountStarlight(ui);
        }
    }

    private void mountAir(ContainerUiAssembler ui) {
        if (ui.builtIn()) {
            // Cover the single pre-painted orb slot of inventory_tiny before drawing the four original frames.
            var cover = new UiBounds(7, 18, 162, 55);
            var kind = Kind.COMPRESSED_AIR;
            var slots = new SlotGrid(kind.slotX(0) - cover.x(), kind.slotY() - cover.y(), kind.machineSlots(), 1);
            ui.panel().add(new CustomDrawElement(UiLayer.BEHIND_SLOTS, cover, c -> {
                var graphics = c.graphics();
                graphics.fill(0, 0, cover.width(), cover.height(), 0xFFC6C6C6);
                for (int index = 0; index < slots.capacity(); index++) {
                    SlotFrame.VANILLA.draw(graphics, slots.frameBounds(index));
                }
            }));
        }
        ui.draw("upgrades", new UiBounds(53, 19, 115, 10), UiLayer.FOREGROUND,
                c -> c.graphics().drawString(font, Component.translatable("menu.mmcece.compressed_air.upgrades"), 0, 0, LABEL, false));
        ui.draw("pressure", new UiBounds(7, 29, 40, 40), UiLayer.BEHIND_SLOTS, c -> {
            if (Mods.PNEUMATIC_CRAFT.isLoaded() && menu.value(1) > 0) {
                var area = c.bounds();
                c.graphics().pose().translate(-area.x(), -area.y(), 0);
                CompressedAirGauge.render(c.graphics(), font, menu.value(0) / (float) menu.value(1),
                        Float.intBitsToFloat(menu.value(2)), Float.intBitsToFloat(menu.value(3)),
                        area.x() + area.width() / 2, area.y() + area.height() / 2);
            }
        });
    }

    private int starlight(String source) {
        return switch (source) {
            case "sky" -> menu.value(2);
            case "unattuned" -> menu.value(3);
            case "attuned" -> Math.max(0, menu.value(0) - menu.value(2) - menu.value(3));
            default -> throw new IllegalArgumentException(source);
        };
    }

    private void mountStarlight(ContainerUiAssembler ui) {
        int y = 24;
        for (var source : new String[] { "sky", "unattuned", "attuned" }) {
            ui.draw(source, new UiBounds(8, y, 160, 10), UiLayer.FOREGROUND, c -> {
                var value = NumberFormat.getNumberInstance().format(starlight(source) / 1_000D);
                c.graphics().drawString(font, Component.translatable("menu.mmcece.starlight." + source, value), 0, 0, LABEL, false);
            });
            y += 12;
        }
        var area = ui.place("gauge", new UiBounds(6, 69, 165, 10));
        var rule = ui.rule("gauge");
        ui.panel().add(new CustomDrawElement(rule.layerOr(UiLayer.BEHIND_SLOTS), area, c -> {
            int capacity = menu.value(1);
            int width = 0;
            if (capacity > 0) {
                width = (int) ((long) area.width() * Math.min(menu.value(0), capacity) / capacity);
            }
            c.graphics().fill(0, 0, width, area.height(), 0xFF8CA6EB);
        }).visibleWhen(rule.visible()));
        ui.panel().add(new CustomDrawElement(UiLayer.OVERLAY, area, this::stockTooltip).visibleWhen(rule.visible()));
    }

    private void stockTooltip(UiRenderContext context) {
        var area = context.bounds();
        int mouseX = context.mouseX() + area.x();
        int mouseY = context.mouseY() + area.y();
        if (isHovering(area.x() - leftPos, area.y() - topPos, area.width(), area.height(), mouseX, mouseY)) {
            var format = NumberFormat.getNumberInstance();
            context.graphics().pose().translate(-area.x(), -area.y(), 0);
            context.graphics().renderTooltip(font, Component.translatable("menu.mmcece.starlight.stock",
                    format.format(menu.value(0) / 1_000D), format.format(menu.value(1) / 1_000D)), mouseX, mouseY);
        }
    }
}
