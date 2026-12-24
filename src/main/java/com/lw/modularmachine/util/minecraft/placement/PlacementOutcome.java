package com.lw.modularmachine.util.minecraft.placement;

/** Internal placement results shared by execution and diagnostics. */
public enum PlacementOutcome {
    PLACED,
    MISSING,
    UNLOADED,
    OUTSIDE_WORLD,
    NO_PERMISSION,
    MANUAL,
    INVALID_STATE,
    SUPPORT,
    COLLISION,
    REJECTED,
    CHANGED,
    BUSY,
    FLUID_VAPORIZES,
    ERROR
}
