package com.lw.modularmachine.client.upgrade;

import com.lw.modularmachine.network.SnapshotPages;
import com.lw.modularmachine.network.upgrade.UpgradeDescriptionPayloads;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;

/**
 * One currently inspected item, refreshed at most once per second without
 * running server scripts on the client.
 */
@EventBusSubscriber(modid = "mmcece", value = Dist.CLIENT)
public final class UpgradeItemTooltips {

    private static final SnapshotPages.Receiver<List<String>> pages = new SnapshotPages.Receiver<>(
            UpgradeDescriptionPayloads.LINES);
    private static ItemStack inspected = ItemStack.EMPTY;
    private static List<String> lines = List.of();
    private static final TooltipRequest request = new TooltipRequest();
    static {
        UpgradeDescriptionPayloads.setReceiver(UpgradeItemTooltips::accept);
    }

    private UpgradeItemTooltips() {}

    private static void accept(UpgradeDescriptionPayloads.Response response) {
        var level = Minecraft.getInstance().level;
        if (request.accepts(response.part().sequence()) && level != null) {
            var next = pages.accept(response.part(), level.registryAccess());
            request.received(level.getGameTime(), next != null);
            if (next != null) {
                lines = next;
            }
        }
    }

    @SubscribeEvent
    public static void tooltip(ItemTooltipEvent event) {
        var client = Minecraft.getInstance();
        if (client.level == null || client.getConnection() == null || event.getItemStack().isEmpty()) {
            return;
        }
        long now = client.level.getGameTime();
        if (!ItemStack.isSameItemSameComponents(inspected, event.getItemStack()) || inspected.getCount() != event.getItemStack().getCount()) {
            inspected = event.getItemStack().copy();
            lines = List.of();
            pages.clear();
            request.invalidate();
        }
        long sequence = request.begin(now);
        if (sequence != 0) {
            pages.clear();
            PacketDistributor.sendToServer(new UpgradeDescriptionPayloads.Request(sequence, inspected));
        }
        for (var line : lines) {
            event.getToolTip().add(Component.translatable(line));
        }
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        inspected = ItemStack.EMPTY;
        lines = List.of();
        pages.clear();
        request.logout();
    }
}
