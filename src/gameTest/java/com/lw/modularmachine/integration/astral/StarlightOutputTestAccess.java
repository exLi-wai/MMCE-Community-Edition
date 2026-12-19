package com.lw.modularmachine.integration.astral;

import com.lw.modularmachine.blockentity.astralsorcery.StarlightHatch;
import hellfirepvp.astralsorcery.common.starlight.transmission.StarlightTransmissionPacket;

/** Test access to the real emitter; it does not install links or replace network nodes. */
public final class StarlightOutputTestAccess {
  private StarlightOutputTestAccess() {
  }

  public static StarlightTransmissionPacket emit(StarlightHatch.Output hatch) {
    return hatch.emit().orElseThrow();
  }
}
