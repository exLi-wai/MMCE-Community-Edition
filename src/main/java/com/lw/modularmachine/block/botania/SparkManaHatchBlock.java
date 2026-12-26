package com.lw.modularmachine.block.botania;

import com.lw.modularmachine.api.component.ResourceSelectorBlock;
import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.blockentity.botania.SparkManaHatchBlockEntity;
import com.lw.modularmachine.config.MachineConfig;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.List;

public final class SparkManaHatchBlock extends MMBaseBlock<SparkManaHatchBlockEntity> implements ResourceSelectorBlock {

    public SparkManaHatchBlock(Properties properties) {
        super(properties);
    }

    public List<Component> registrationTooltipLines(ItemStack stack) {
        var data = stack.get(DataComponents.BLOCK_ENTITY_DATA);
        long stored = data == null ? 0 : data.copyTag().getLong(SparkManaHatchBlockEntity.MANA);
        int capacity = MachineConfig.sparkManaCapacity();
        int mana = (int) Math.clamp(stored, 0, Integer.MAX_VALUE);
        return List.of(Component.translatable("tooltip.mmcece.spark_mana_hatch", mana, capacity).withStyle(ChatFormatting.GRAY));
    }
}
