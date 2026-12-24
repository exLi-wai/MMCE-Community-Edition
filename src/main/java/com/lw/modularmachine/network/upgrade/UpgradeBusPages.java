package com.lw.modularmachine.network.upgrade;

import com.lw.modularmachine.network.SnapshotPages;

import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.function.Consumer;

/**
 * The menu owns one ordered transfer. The complete status is never a network
 * packet.
 */
public final class UpgradeBusPages {

    public static final StreamCodec<RegistryFriendlyByteBuf, Page> CODEC = StreamCodec
            .of(UpgradeBusPages::write, UpgradeBusPages::read);

    private UpgradeBusPages() {}

    public record Page(int containerId, BlockPos position, SnapshotPages.Part part) implements CustomPacketPayload {

        public Page {
            if (containerId < 0) {
                throw new IllegalArgumentException("Invalid upgrade menu");
            }
        }

        @Override
        public Type<Page> type() {
            return UpgradeBusPayloads.TYPE;
        }
    }

    public static void send(UpgradeBusPayloads.Status status, long sequence, RegistryAccess registries, Consumer<Page> sink) {
        SnapshotPages.send(
                status,
                UpgradeBusPayloads.CODEC,
                sequence,
                registries,
                part -> sink.accept(new Page(status.containerId(), status.position(), part)));
    }

    private static void write(RegistryFriendlyByteBuf buffer, Page page) {
        buffer.writeVarInt(page.containerId());
        buffer.writeBlockPos(page.position());
        SnapshotPages.write(buffer, page.part());
    }

    private static Page read(RegistryFriendlyByteBuf buffer) {
        return new Page(buffer.readVarInt(), buffer.readBlockPos(), SnapshotPages.read(buffer));
    }

    public static final class Receiver {

        private final SnapshotPages.Receiver<UpgradeBusPayloads.Status> pages = new SnapshotPages.Receiver<>(
                UpgradeBusPayloads.CODEC);

        public UpgradeBusPayloads.Status accept(Page page, int container, BlockPos position, RegistryAccess registries) {
            if (page.containerId() != container || !page.position().equals(position)) {
                return null;
            }
            var status = pages.accept(page.part(), registries);
            if (status != null && (status.containerId() != container || !status.position().equals(position))) {
                throw new IllegalArgumentException("Upgrade status does not match its menu");
            }
            return status;
        }

        public void clear() {
            pages.clear();
        }
    }
}
