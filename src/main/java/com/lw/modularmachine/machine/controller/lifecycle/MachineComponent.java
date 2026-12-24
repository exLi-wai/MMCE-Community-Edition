package com.lw.modularmachine.machine.controller.lifecycle;

/**
 * Internal server-side callbacks, ordered by the owning controller's assembly.
 */
public interface MachineComponent {

    default void onAttached() {}

    default void onMachineLoad(MachineComponentManager manager) {}

    /**
     * Discard transient proofs before registration replacement or NBT restore.
     * Placement can create a registration before load. This callback must also be
     * safe with no active subscriptions or level.
     */
    default void onContextInvalidated() {}

    /** Same-instance NBT restore. Keep per-game-tick attempt fences. */
    default void onMachineRestored() {}

    default void onStructurePending() {}

    default void onStructureFormed() {}

    default void onStructureInvalidated() {}

    default void onMachineReload() {}

    default void onMachineDestroyed() {}

    default void onMachineUnload() {}

    default void onDetached() {}
}
