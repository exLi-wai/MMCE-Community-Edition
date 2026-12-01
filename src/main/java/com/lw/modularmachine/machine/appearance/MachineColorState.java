package com.lw.modularmachine.machine.appearance;

import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.config.MachineConfig;
import net.minecraft.nbt.CompoundTag;
import org.jetbrains.annotations.ApiStatus;

/**
 * A component can have an explicit color even when it matches the configured
 * default.
 */
@ApiStatus.Internal
public final class MachineColorState {
  private int color = MachineConfig.defaultCasingColor();
  private boolean assigned;

  public int color() {
    return color;
  }

  public boolean assigned() {
    return assigned;
  }

  public boolean assign(int rgb) {
    int normalized = rgb & 0xFFFFFF;
    if (assigned && color == normalized) {
      return false;
    }
    color = normalized;
    assigned = true;
    return true;
  }

  public void restore(CompoundTag tag) {
    assigned = tag.contains(MachineColorable.COLOR_TAG);
    color = MachineColorable.load(tag);
  }
}
