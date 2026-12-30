package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.component.HatchChannelSpec;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.util.Mods;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.List;

/** The tab and its page share a selection, but only the tab occupies space outside the window. */
final class HatchChannelTab extends UiElement {

    private static final int WIDTH = 24;
    private static final int HEIGHT = 22;
    private static final int PITCH = WIDTH + 2;
    private static final int RISE = HEIGHT + 2;
    private static final GuiTextures.Atlas FRAME = new GuiTextures.Atlas(ResourceLocation.parse("mmcece:textures/gui/inventory_ludicrous.png"), 256, 256);
    private static final GuiTextures.Atlas ENERGY = new GuiTextures.Atlas(ResourceLocation.parse("mmcece:textures/gui/guibar.png"), 256, 256);

    private final TabPaneElement pane;
    private final HatchChannelSpec channel;
    private final int index;
    private final List<Component> tooltip;
    private ItemStack icon;

    static TabPaneElement mount(AbsoluteLayer panel, List<HatchChannelSpec> channels, int inventoryTop) {
        int width = panel.bounds().width() - 12;
        boolean outside = panel.bounds().y() >= RISE;
        int y, top;
        if (outside) {
            y = -RISE;
            top = 5;
        } else {
            y = 4;
            top = y + HEIGHT + 2;
        }
        var pane = panel.add(new TabPaneElement(new UiBounds(6, top, width, inventoryTop - top - 3), 0));
        int capacity = (width + 2) / PITCH;
        if (channels.size() > capacity) {
            capacity -= 2;
            if (capacity < 1) {
                throw new IllegalArgumentException("No space for channel tabs");
            }
            addArrow(panel, pane, 6 + capacity * PITCH, y, -capacity, channels.size());
            addArrow(panel, pane, 6 + (capacity + 1) * PITCH, y, capacity, channels.size());
        }
        int perPage = capacity;
        for (int i = 0; i < channels.size(); i++) {
            int page = i / perPage;
            var area = new UiBounds(6 + i % perPage * PITCH, y, WIDTH, HEIGHT);
            panel.add(new HatchChannelTab(area, pane, channels.get(i), i)
                    .visibleWhen(source -> pane.activeIndex() / perPage == page));
        }
        return pane;
    }

    private static void addArrow(AbsoluteLayer panel, TabPaneElement pane, int x, int y, int step, int count) {
        var area = new UiBounds(x, y, WIDTH, HEIGHT);
        String arrow, key;
        if (step < 0) {
            arrow = "<";
            key = "gui.mmcece.port_auto_io.previous";
        } else {
            arrow = ">";
            key = "gui.mmcece.port_auto_io.next";
        }
        var label = Component.translatable(key);
        panel.add(new CustomDrawElement(UiLayer.OVERLAY, area, context -> {
            drawFrame(context.graphics(), false, context.hovered());
            context.graphics().drawCenteredString(context.font(), arrow, WIDTH / 2, 7, 0xFFFFFFFF);
            if (context.hovered()) {
                context.tooltip(List.of(label));
            }
        }, (event, bindings, actions) -> {
            if (event.kind() != UiEvent.Kind.PRESS || event.code() != 0) {
                return false;
            }
            int size = Math.abs(step);
            int pages = Math.ceilDiv(count, size);
            int page = Math.floorMod(pane.activeIndex() / size + Integer.signum(step), pages);
            pane.select(page * size);

            return true;
        }).floating(false));
    }

    private HatchChannelTab(UiBounds area, TabPaneElement pane, HatchChannelSpec channel, int index) {
        super(UiLayer.OVERLAY, area);
        this.pane = pane;
        this.channel = channel;
        this.index = index;
        var kind = channel.spec().kind();
        var resource = Component.translatable("gui.mmcece.port_auto_io." + kind.resource().id().getPath());
        var direction = Component.translatable(kind.isInput() ? "gui.mmcece.hatch.input" : "gui.mmcece.hatch.output");
        tooltip = List.of(Component.translatable("gui.mmcece.port_auto_io.channel", resource, direction, channel.id()));
        floating(false);
    }

    private boolean connected() {
        return bounds().y() < 0 && pane.activeIndex() == index;
    }

    @Override
    UiBounds placement(UiBindingSource bindings) {
        var area = bounds();
        return connected() ? new UiBounds(area.x(), area.y(), WIDTH, RISE + 3) : area;
    }

    @Override
    public boolean input(UiEvent event, UiBindingSource bindings, UiRoot.Actions actions) {
        if (event.kind() == UiEvent.Kind.PRESS && event.code() == 0) {
            pane.select(index);
            return true;
        }
        return false;
    }

    @Override
    public void draw(UiRenderContext context) {
        var graphics = context.graphics();
        boolean joined = connected();
        drawFrame(graphics, joined, context.hovered() || pane.activeIndex() == index);
        drawIcon(graphics, joined ? 5 : 3);
        if (context.hovered()) {
            context.tooltip(tooltip);
        }
    }

    private void drawIcon(GuiGraphics graphics, int y) {
        if (channel.spec().resource() == ResourceType.ENERGY) {
            graphics.fill(7, y, 17, y + 16, 0xFF242424);
            ENERGY.draw(graphics, 8, y + 3, 202, 49, 8, 12);
            return;
        }
        if (icon == null) {
            icon = itemIcon(channel.spec().resource());
        }
        // The GUI renderer handles the chest's special renderer and the tank's block model.
        graphics.renderItem(icon, 4, y);
    }

    private static ItemStack itemIcon(ResourceType type) {
        if (type == ResourceType.ITEM) {
            return new ItemStack(Blocks.CHEST);
        }
        if (type == ResourceType.FLUID) {
            return new ItemStack(Items.BUCKET);
        }
        var tank = ResourceLocation.fromNamespaceAndPath(Mods.MEKANISM.modid, "basic_chemical_tank");
        return new ItemStack(BuiltInRegistries.BLOCK.getOptional(tank).orElse(Blocks.CAULDRON));
    }

    // The outer 12 pixels on each side of the upper inventory are free of slots.
    private static void drawFrame(GuiGraphics graphics, boolean connected, boolean highlight) {
        int height = connected ? RISE : HEIGHT - 5;
        FRAME.draw(graphics, 0, 0, 0, 0, 12, height);
        FRAME.draw(graphics, 12, 0, 164, 0, 12, height);
        if (connected) {
            // Leave the panel's black outline on either side and join the two bevels.
            FRAME.draw(graphics, 1, height, 1, 4, 11, 3);
            FRAME.draw(graphics, 12, height, 164, 4, 11, 3);
        } else {
            FRAME.draw(graphics, 0, height, 0, 161, 12, 5);
            FRAME.draw(graphics, 12, height, 164, 161, 12, 5);
            if (!highlight) {
                graphics.fill(3, 3, WIDTH - 3, HEIGHT - 3, 0x40000000);
            }
        }
    }
}
