package com.lw.modularmachine.item;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;
import java.util.function.Function;

/** Base item for dynamic content whose common tooltip lines come from its registration chain. */
public abstract class MachineTooltipItem extends Item {

    private List<Function<ItemStack, Component>> registeredTooltips = List.of();
    private boolean registeredTooltipsInstalled;

    protected MachineTooltipItem(Properties properties) {
        super(properties);
    }

    /** Internal registration hook called once when this item instance is created. */
    public final void installRegisteredTooltips(List<Function<ItemStack, Component>> tooltips) {
        if (registeredTooltipsInstalled) {
            throw new IllegalStateException("Registered tooltips were already installed for " + this);
        }
        registeredTooltipsInstalled = true;
        registeredTooltips = List.copyOf(tooltips);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        registeredTooltips.forEach(registeredTooltip -> tooltip.add(registeredTooltip.apply(stack)));
    }
}
