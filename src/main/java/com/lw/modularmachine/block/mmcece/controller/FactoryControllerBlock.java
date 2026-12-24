package com.lw.modularmachine.block.mmcece.controller;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog.Entry;
import com.lw.modularmachine.machine.factory.FactoryPortableData;
import com.lw.modularmachine.machine.orientation.ControllerOrientationActions;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.storage.loot.LootParams.Builder;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;

import org.jetbrains.annotations.NotNull;

import java.util.List;

public final class FactoryControllerBlock extends ControllerBlock<FactoryControllerBlockEntity> {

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

    public FactoryControllerBlock(Properties properties) {
        this(properties, null);
    }

    public FactoryControllerBlock(Properties properties, Entry dedicated) {
        super(properties, dedicated);
    }

    @Override
    public BlockState getStateForPlacement(@NotNull BlockPlaceContext context) {
        if (dedicated != null && !context.getLevel().isClientSide) {
            var definition = StructureService.definition(dedicated.machine());
            if (definition == null) {
                return null;
            }
            var selected = ControllerOrientationActions.placement(
                    context.getNearestLookingDirection(),
                    context.getHorizontalDirection(),
                    definition.allowedOrientationMask());
            return selected.map(machineOrientation -> withOrientation(defaultBlockState(), machineOrientation)).orElse(null);
        }
        return withOrientation(
                defaultBlockState(),
                ControllerOrientationActions
                        .preferredPlacement(context.getNearestLookingDirection(), context.getHorizontalDirection()));
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        return openMenu(level, pos, player);
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, Builder params) {
        var drops = super.getDrops(state, params);
        var factory = matchingEntity(params.getOptionalParameter(LootContextParams.BLOCK_ENTITY));
        if (factory != null) {
            writeDropData(
                    drops,
                    factory,
                    stack -> FactoryPortableData.pack(stack, factory.portableData(params.getLevel().registryAccess())));
        }
        return drops;
    }
}
