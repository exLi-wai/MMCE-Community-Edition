package com.lw.modularmachine.machine.network;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;

import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidUtil;

import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Internal quantity-free container samples shared by server configuration and
 * recipe viewer drops.
 */
public final class NetworkResourceSamples {

    private static final Map<ResourceType, Function<ItemStack, Optional<NetworkHatchResource>>> SAMPLERS = Map.of(
            ResourceType.ITEM,
            sample -> Optional.of(new NetworkHatchResource.Item(sample)),
            ResourceType.FLUID,
            sample -> FluidUtil.getFluidContained(sample).filter(fluid -> !fluid.isEmpty())
                    .map(NetworkHatchResource.Fluid::new),
            ResourceType.CHEMICAL,
            sample -> {
                var chemical = ChemicalPlatform.sampleContainer(sample);

                return chemical.isEmpty() ? Optional.empty() : Optional
                        .of(new NetworkHatchResource.Chemical(chemical.chemical()));
            });

    private NetworkResourceSamples() {}

    public static Optional<NetworkHatchResource> sample(ResourceType resource, ItemStack carried) {
        var sampler = SAMPLERS.get(resource);
        if (sampler == null || carried.isEmpty()) {
            return Optional.empty();
        }

        return sampler.apply(carried.copyWithCount(1));
    }
}
