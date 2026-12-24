package com.lw.modularmachine.block.mmcece.controller;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog.Entry;
import com.lw.modularmachine.machine.orientation.ControllerOrientationActions;
import com.lw.modularmachine.machine.orientation.ControllerPlacementData;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;

import java.util.List;

public final class MachineControllerBlock extends ControllerBlock<MachineControllerBlockEntity> {

    public static final IntegerProperty ROLL = IntegerProperty.create("roll", 0, 3);

    @Override
    protected IntegerProperty rollProperty() {
        return ROLL;
    }

    public static MachineOrientation orientationOf(BlockState state) {
        return ControllerBlock.orientationOf(state, ROLL);
    }

    public static BlockState withOrientation(BlockState state, MachineOrientation orientation) {
        return ControllerBlock.withOrientation(state, orientation, ROLL);
    }

    public MachineControllerBlock(Properties properties) {
        this(properties, null);
    }

    public MachineControllerBlock(Properties properties, Entry dedicated) {
        super(properties, dedicated);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        var binding = dedicated == null ? ControllerPlacementData
                .fromStack(context.getItemInHand()) : new ControllerPlacementData(dedicated.machine(), false);
        var horizontal = context.getHorizontalDirection();
        var fallback = MachineOrientation.of(horizontal.getOpposite(), 0);
        if (context.getLevel().isClientSide) {
            var preferred = !binding.opaque() ? ControllerOrientationActions
                    .preferredPlacement(context.getNearestLookingDirection(), horizontal) : fallback;
            return withOrientation(defaultBlockState(), preferred);
        }
        var definition = binding.opaque() ? null : StructureService.definition(binding.machineId());
        if (definition == null) {
            var preferred = binding.opaque() || !ControllerPlacementData.UNBOUND_MACHINE.equals(binding.machineId()) ? fallback : ControllerOrientationActions.preferredPlacement(context.getNearestLookingDirection(), horizontal);
            return withOrientation(defaultBlockState(), preferred);
        }
        var selected = ControllerOrientationActions.placement(context.getNearestLookingDirection(), horizontal, definition.allowedOrientationMask());
        if (selected.isEmpty()) {
            if (context.getPlayer() != null) {
                context.getPlayer().displayClientMessage(Component.translatable("message.mmcece.placement_not_allowed"), true);
            }
            return null;
        }
        return withOrientation(defaultBlockState(), selected.get());
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        return openMenu(level, pos, player);
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        List<ItemStack> drops = super.getDrops(state, params);
        var controller = matchingEntity(params.getOptionalParameter(LootContextParams.BLOCK_ENTITY));
        if (controller != null) {
            writeDropData(drops, controller, stack -> controller.portableData(params.getLevel().registryAccess()));
        }

        return drops;
    }
}
