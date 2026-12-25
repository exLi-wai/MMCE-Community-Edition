package com.lw.modularmachine.block.ae2;

import com.lw.modularmachine.block.HatchBlock;
import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.blockentity.ae2.NetworkHatchBlockEntity;
import com.lw.modularmachine.machine.component.HatchBlockVariants;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.HatchSpec;
import com.lw.modularmachine.machine.network.MachineNetworkPlatform;
import com.lw.modularmachine.menu.hatch.HatchMenuHost;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;

import java.util.List;

/**
 * Network-fed physical buffers; the block does not link to an external network
 * API.
 */
public final class NetworkHatchBlock extends MMBaseBlock<NetworkHatchBlockEntity> implements HatchBlock {

    private final HatchDefinition definition;

    public NetworkHatchBlock(Properties properties, HatchKind kind) {
        super(properties);
        definition = HatchDefinition.single(HatchBlockVariants.networkPath(kind), HatchSpec.network(kind));
    }

    @Override
    public HatchDefinition hatchDefinition() {
        return definition;
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(
                Component.translatable("tooltip.mmcece.network_port", spec().rows(), spec().itemSlotLimit())
                        .withStyle(ChatFormatting.GRAY));
        if (kind().isInput()) {
            tooltip.add(Component.translatable("tooltip.mmcece.input_group").withStyle(ChatFormatting.GRAY));
        }
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        MachineNetworkPlatform
                .assignOwner(this, level, pos, placer, (host, player) -> host.connection().setOwningPlayer(player));
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        return HatchMenuHost.openFromBlock(this, level, pos, player);
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        var drops = super.getDrops(state, params);
        var hatch = matchingEntity(params.getOptionalParameter(LootContextParams.BLOCK_ENTITY));
        if (hatch != null) {
            writeDropData(drops, hatch, stack -> hatch.portableData(params.getLevel().registryAccess()));
        }
        return drops;
    }
}
