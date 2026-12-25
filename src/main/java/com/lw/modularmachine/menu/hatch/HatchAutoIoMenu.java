package com.lw.modularmachine.menu.hatch;

import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.menu.PlayerInventorySlots;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.DataSlot;

import java.util.Map;

/**
 * One menu property carries the six faces, permission and last processed click
 * atomically.
 */
public interface HatchAutoIoMenu {

    int FIRST_FACE_BUTTON = 4096;
    int ACK_MASK = 255;

    ResourceLocation hatchId();

    boolean positionSlots(Map<Integer, PlayerInventorySlots.Position> visible);

    default BlockPos hatchPosition() {
        return faceSettings().hatch.getBlockPos();
    }

    default boolean inputHatch() {
        return faceSettings().hatch.resources().kind().isInput();
    }

    default boolean canGroupInput() {
        return faceSettings().hatch.resources().configuration().canGroupInput();
    }

    FaceSettings faceSettings();

    default int autoIoMask() {
        return faceSettings().get() & 63;
    }

    default boolean mayEditAutoIo() {
        return (faceSettings().get() & 64) != 0;
    }

    default int autoIoAcknowledgement() {
        return faceSettings().get() >>> 7 & ACK_MASK;
    }

    default boolean autoIoEnabled(Direction face) {
        return (autoIoMask() & (1 << face.get3DDataValue())) != 0;
    }

    default boolean canConfigureAutoIo() {
        return faceSettings().hatch.resources().configuration().canConfigureAutoIo() && faceSettings().hatch.resources().schemaSupported();
    }

    static int button(Direction face, boolean enabled, int sequence) {
        return FIRST_FACE_BUTTON + ((sequence & ACK_MASK) << 4) + face.get3DDataValue() * 2 + (enabled ? 1 : 0);
    }

    default boolean handleAutoIoButton(Player player, int button) {
        int code = button - FIRST_FACE_BUTTON;
        int action = code & 15;
        if (code < 0 || code >>> 4 > ACK_MASK || action >= 12 || !(player instanceof ServerPlayer) || player != faceSettings().viewer) {
            return false;
        }
        faceSettings().acknowledgement = code >>> 4;
        return mayEditAutoIo() && faceSettings().hatch.resources().configuration()
                .setAutoIoEnabled(Direction.from3DDataValue(action / 2), (action & 1) != 0);
    }

    final class FaceSettings extends DataSlot {

        private final MachineHatchBlockEntity hatch;
        private final Player viewer;
        private int acknowledgement;
        private int clientValue;

        FaceSettings(MachineHatchBlockEntity hatch, Player viewer) {
            this.hatch = hatch;
            this.viewer = viewer;
        }

        @Override
        public int get() {
            if (!(viewer instanceof ServerPlayer player)) {
                return clientValue;
            }
            boolean editable = hatch.resources().configuration().canConfigureAutoIo() && hatch.mayConfigure(player);
            return acknowledgement << 7 | (editable ? 64 : 0) | hatch.resources().configuration().autoIoMask();
        }

        @Override
        public void set(int value) {
            clientValue = value;
        }
    }
}
