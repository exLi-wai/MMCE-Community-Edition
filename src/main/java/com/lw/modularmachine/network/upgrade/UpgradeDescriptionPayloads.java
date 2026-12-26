package com.lw.modularmachine.network.upgrade;

import com.lw.modularmachine.machine.upgrade.UpgradeDescriptionService;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.SnapshotPages;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Bounded pure tooltip requests; the server owns and executes all script
 * descriptions.
 */
public final class UpgradeDescriptionPayloads {

    public static final MachineNetwork.Message<Request> REQUEST = MachineNetwork.message(Request.class,
            ResourceLocation.parse("mmcece:upgrade_tooltip_request"));
    public static final MachineNetwork.Message<Response> RESPONSE = MachineNetwork.message(Response.class,
            ResourceLocation.parse("mmcece:upgrade_tooltip_response"));
    private static final Map<ServerPlayer, Long> LAST_REQUEST = new WeakHashMap<>();
    public static final StreamCodec<RegistryFriendlyByteBuf, List<String>> LINES = StreamCodec
            .of(UpgradeTextCodec::write, UpgradeTextCodec::read);
    public static final StreamCodec<RegistryFriendlyByteBuf, Response> PAGE = StreamCodec.of(
            (buffer, response) -> SnapshotPages.write(buffer, response.part()),
            buffer -> new Response(SnapshotPages.read(buffer)));

    public record Request(long sequence, ItemStack stack) {

        public Request {
            stack = stack.copy();
        }

        @Override
        public ItemStack stack() {
            return stack.copy();
        }
    }

    public record Response(SnapshotPages.Part part) {}

    public static final StreamCodec<RegistryFriendlyByteBuf, Request> REQUEST_CODEC = StreamCodec.of(
            (RegistryFriendlyByteBuf buffer, Request request) -> {
                buffer.writeVarLong(request.sequence());
                ItemStack.OPTIONAL_STREAM_CODEC.encode(buffer, request.stack());
            }, buffer -> new Request(buffer.readVarLong(), ItemStack.OPTIONAL_STREAM_CODEC.decode(buffer)));

    private UpgradeDescriptionPayloads() {}

    public static void handleRequest(Request request, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player) || request.sequence() <= 0 || request.stack().isEmpty()) return;
        long now = player.serverLevel().getGameTime();
        var last = LAST_REQUEST.get(player);
        if (last != null && now >= last && now - last < 5) return;
        LAST_REQUEST.put(player, now);
        List<String> lines;
        try {
            lines = UpgradeDescriptionService.describe(request.stack(), false, null, null);
        } catch (RuntimeException invalid) {
            lines = List.of();
        }
        SnapshotPages.send(lines, LINES, request.sequence(), player.registryAccess(),
                part -> MachineNetwork.sendToPlayer(player, RESPONSE, new Response(part)));
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        LAST_REQUEST.clear();
    }
}
