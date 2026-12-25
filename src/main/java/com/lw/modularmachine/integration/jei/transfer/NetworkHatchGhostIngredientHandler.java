package com.lw.modularmachine.integration.jei.transfer;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.client.screen.network.NetworkHatchScreen;
import com.lw.modularmachine.integration.mekanism.jei.MekanismGhostIngredients;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.machine.network.NetworkResourceSamples;
import com.lw.modularmachine.util.Mods;

import net.minecraft.client.renderer.Rect2i;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;

import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.handlers.IGhostIngredientHandler;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.neoforge.NeoForgeTypes;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * JEI drops configure prototypes; they never insert real items or network
 * stock.
 */
public final class NetworkHatchGhostIngredientHandler implements IGhostIngredientHandler<NetworkHatchScreen> {

    @Override
    public <I> List<Target<I>> getTargetsTyped(NetworkHatchScreen screen, ITypedIngredient<I> ingredient, boolean doStart) {
        if (!screen.canAcceptGhosts() || convert(
                screen.getMenu().hatch().resources().kind().resource(),
                ingredient.getType(),
                ingredient.getIngredient()).isEmpty()) {
            return List.of();
        }
        var status = screen.getMenu().status();
        if (status == null || !screen.canAcceptGhosts()) {
            return List.of();
        }
        int count = status.snapshot().rows().size();
        var targets = new ArrayList<Target<I>>(count);
        for (int index = 0; index < count; index++) {
            int slot = index;
            targets.add(new Target<>() {

                private Rect2i advertised = screen.ghostArea(slot);

                @Override
                public Rect2i getArea() {
                    // JEI can retain a target across a resize or resource reload.
                    advertised = screen.canAcceptGhosts() ? screen.ghostArea(slot) : new Rect2i(0, 0, 0, 0);
                    return new Rect2i(advertised.getX(), advertised.getY(), advertised.getWidth(), advertised.getHeight());
                }

                @Override
                public void accept(I dropped) {
                    if (!screen.canAcceptGhosts() || !sameArea(advertised, screen.ghostArea(slot))) {
                        return;
                    }
                    convert(screen.getMenu().hatch().resources().kind().resource(), ingredient.getType(), dropped).ifPresent(
                            resource -> screen.acceptGhost(slot, resource, status.session(), status.snapshot().configRevision()));
                }
            });
        }

        return List.copyOf(targets);
    }

    private static boolean sameArea(Rect2i expected, Rect2i actual) {
        return expected.getX() == actual.getX() && expected.getY() == actual.getY() && expected.getWidth() == actual.getWidth() && expected.getHeight() == actual.getHeight();
    }

    private static <I> Optional<NetworkHatchResource> convert(ResourceType resource, IIngredientType<I> type, I ingredient) {
        if (type.equals(VanillaTypes.ITEM_STACK) && ingredient instanceof ItemStack item && !item.isEmpty()) {
            return NetworkResourceSamples.sample(resource, item);
        }
        if (resource == ResourceType.FLUID && type.equals(NeoForgeTypes.FLUID_STACK) && ingredient instanceof FluidStack fluid && !fluid.isEmpty()) {
            return Optional.of(new NetworkHatchResource.Fluid(fluid));
        }
        if (resource == ResourceType.CHEMICAL && Mods.MEKANISM.isLoaded()) {
            return MekanismGhostIngredients.convert(type, ingredient);
        }
        return Optional.empty();
    }

    @Override
    public void onComplete() {}
}
