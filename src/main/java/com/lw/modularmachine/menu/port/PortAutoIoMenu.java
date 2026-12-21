package com.lw.modularmachine.menu.port;

import com.lw.modularmachine.menu.PlayerInventorySlots;
import com.lw.modularmachine.blockentity.MachinePortBlockEntity;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.DataSlot;

/**
 * One menu property carries the six faces, permission and last processed click
 * atomically.
 */
public interface PortAutoIoMenu {
  int FIRST_FACE_BUTTON = 4096;
  int ACK_MASK = 255;

  MachinePortBlockEntity port();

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
    return port().resources().canConfigureAutoIo() && port().resources().schemaSupported();
  }

  static int button(Direction face, boolean enabled, int sequence) {
    return FIRST_FACE_BUTTON + ((sequence & ACK_MASK) << 4) + face.get3DDataValue() * 2 + (enabled ? 1 : 0);
  }

  default boolean handleAutoIoButton(Player player, int button) {
    int code = button - FIRST_FACE_BUTTON;
    int action = code & 15;
    if (code < 0
        || code >>> 4 > ACK_MASK
        || action >= 12
        || !(player instanceof ServerPlayer)
        || player != faceSettings().viewer) {
      return false;
    }
    faceSettings().acknowledgement = code >>> 4;
    return mayEditAutoIo()
        && port().resources().setAutoIoEnabled(Direction.from3DDataValue(action / 2), (action & 1) != 0);
  }

  final class FaceSettings extends DataSlot {
    private final MachinePortBlockEntity port;
    private final Player viewer;
    private int acknowledgement;
    private int clientValue;

    FaceSettings(MachinePortBlockEntity port, Player viewer) {
      this.port = port;
      this.viewer = viewer;
    }

    @Override
    public int get() {
      if (!(viewer instanceof ServerPlayer player)) {
        return clientValue;
      }
      boolean editable = port.resources().canConfigureAutoIo()
          && port.resources().schemaSupported()
          && !port.isRemoved()
          && !player.isSpectator()
          && player.mayBuild()
          && PlayerInventorySlots.withinReach(player, port)
          && player.serverLevel().mayInteract(player, port.getBlockPos());
      return acknowledgement << 7 | (editable ? 64 : 0) | port.resources().autoIoMask();
    }

    @Override
    public void set(int value) {
      clientValue = value;
    }
  }
}
