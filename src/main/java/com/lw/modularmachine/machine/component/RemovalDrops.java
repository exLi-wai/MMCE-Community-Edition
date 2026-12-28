package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.BlockEntityComponent;

import net.minecraft.world.item.ItemStack;

import java.util.List;

/** Optional, terminal participation in a real block replacement. Never dispatched on detach. */
public interface RemovalDrops extends BlockEntityComponent {

    /** Seal once, without calling out. Decline for carried data or an unavailable component. */
    boolean claimRemoval();

    /** If busy, arrange one wakeup after resolution. The wakeup must only enqueue host work. */
    default boolean deferRemoval(Runnable wakeup) {
        return false;
    }

    /** Drain the sealed instance into the shared batch without publishing world drops. */
    void collectRemovalDrops(List<ItemStack> drops);
}
