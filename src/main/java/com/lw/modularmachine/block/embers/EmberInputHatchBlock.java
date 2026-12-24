package com.lw.modularmachine.block.embers;

import com.lw.modularmachine.api.component.ResourceSelectorBlock;
import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.blockentity.embers.EmberInputHatchBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.component.EmberHatchTier;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import com.rekindled.embers.util.DecimalFormats;

import java.util.List;

public final class EmberInputHatchBlock extends MMBaseBlock<EmberInputHatchBlockEntity> implements ResourceSelectorBlock {

    private final EmberHatchTier tier;

    public EmberInputHatchBlock(Properties properties, EmberHatchTier tier) {
        super(properties);
        this.tier = tier;
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        var data = stack.get(DataComponents.BLOCK_ENTITY_DATA);
        long stored = data == null ? 0 : data.copyTag().getLong(EmberInputHatchBlockEntity.STORED_AMOUNT_TAG);
        long amount = Math.max(0, stored);
        var format = DecimalFormats.getDecimalFormat("embers.decimal_format.ember");
        tooltip.add(Component.translatable(
                "embers.tooltip.item.ember",
                format.format(amount / 1_000_000.0),
                format.format(MachineConfig.emberInputCapacity(tier))).withStyle(ChatFormatting.GRAY));
    }

    public EmberHatchTier tier() {
        return tier;
    }
}
