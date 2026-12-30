package com.lw.modularmachine.block.astralsorcery;

import com.lw.modularmachine.api.component.ResourceSelectorBlock;
import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.blockentity.astralsorcery.StarlightComponent;
import com.lw.modularmachine.blockentity.astralsorcery.StarlightInputHatch;
import com.lw.modularmachine.blockentity.astralsorcery.StarlightOutputHatch;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.component.StarlightInputTier;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

import hellfirepvp.astralsorcery.common.lib.BlocksAS;

import java.util.ArrayList;
import java.util.List;

public final class StarlightHatchBlock<T extends BlockEntity> extends MMBaseBlock<T> implements ResourceSelectorBlock {

    private final boolean input;

    public static StarlightHatchBlock<StarlightInputHatch> input(Properties properties) {
        return new StarlightHatchBlock<>(properties, true);
    }

    public static StarlightHatchBlock<StarlightOutputHatch> output(Properties properties) {
        return new StarlightHatchBlock<>(properties, false);
    }

    private StarlightHatchBlock(Properties properties, boolean input) {
        super(properties);
        this.input = input;
    }

    public List<Component> registrationTooltipLines(ItemStack stack) {
        var tooltip = new ArrayList<Component>();
        if (!input) {
            return List.of();
        }
        var tier = StarlightComponent.inputTier(defaultBlockState());
        int capacity = MachineConfig.starlightInputCapacity(tier);
        tooltip
                .add(Component.translatable("tooltip.mmcece.starlight_input_hatch", capacity).withStyle(ChatFormatting.GRAY));
        if (capacity == tier.capacity()) {
            var altar = tier == StarlightInputTier.BASIC ? BlocksAS.ALTAR_RESONANCE.get() : BlocksAS.ALTAR_RADIANCE.get();
            String comparison = tier == StarlightInputTier.BRILLIANT ? "tooltip.mmcece.starlight_input_hatch.four_times" : "tooltip.mmcece.starlight_input_hatch.same";
            tooltip.add(Component.translatable(comparison, altar.getName()).withStyle(ChatFormatting.GRAY));
        }
        return List.copyOf(tooltip);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos position, Player player, BlockHitResult hit) {
        if (!level.isClientSide && getBlockEntity(level, position) instanceof StarlightComponent.Host hatch) {
            hatch.keyedHatch().openMenu(player);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos position, BlockState replacement, boolean moving) {
        if (!state.is(replacement.getBlock()) && getBlockEntity(level, position) instanceof StarlightComponent.Host hatch) {
            hatch.keyedHatch().owner().onTileEntityRemove(level, position);
        }
        super.onRemove(state, level, position, replacement, moving);
    }
}
