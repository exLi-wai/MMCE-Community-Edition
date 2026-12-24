package com.lw.modularmachine.item.controller;

import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.machine.controller.ownership.ControllerOwnershipService;
import com.lw.modularmachine.machine.factory.FactoryPortableData;
import com.lw.modularmachine.machine.recipe.command.ControllerCommandState;
import com.lw.modularmachine.machine.recipe.execution.PatternRunSources;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** Shared owner validation before the world or carried stack is changed. */
public class ControllerBlockItem extends BlockItem {

    public ControllerBlockItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    protected BlockState getPlacementState(BlockPlaceContext context) {
        var data = context.getItemInHand().get(DataComponents.BLOCK_ENTITY_DATA);
        if (data != null) {
            var root = data.copyTag();
            if (FactoryPortableData.packed(root) && context.getLevel() instanceof ServerLevel server) {
                if (!(getBlock() instanceof FactoryControllerBlock) || !BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(MachineRegistries.FACTORY_CONTROLLER_ENTITY.get()).toString()
                        .equals(root.getString("id"))) {
                    return null;
                }
                root = FactoryPortableData.resolve(server, context.getItemInHand(), root);
                if (root == null) {
                    return null;
                }
            }
            if (root.contains(PatternRunSources.NBT_KEY) && !PatternRunSources.load(root.get(PatternRunSources.NBT_KEY)).valid()) {
                return null;
            }
        }
        return ControllerOwnershipService.validatePlacement(context) ? super.getPlacementState(context) : null;
    }

    @Override
    protected boolean updateCustomBlockEntityTag(BlockPos pos, Level level, Player player, ItemStack stack, BlockState state) {
        var component = stack.get(DataComponents.BLOCK_ENTITY_DATA);
        if (component == null || !(level instanceof ServerLevel server)) {
            return super.updateCustomBlockEntityTag(pos, level, player, stack, state);
        }
        var envelope = component.copyTag();
        var root = FactoryPortableData.resolve(server, stack, envelope);
        if (root == null) {
            return false;
        }
        if (root.contains(ControllerCommandState.NBT_KEY)) {
            ControllerCommandState.sanitizeItemData(root);
        }
        var sanitized = stack.copy();
        sanitized.set(DataComponents.BLOCK_ENTITY_DATA, CustomData.of(root));

        boolean restored = super.updateCustomBlockEntityTag(pos, level, player, sanitized, state);
        if (restored) {
            FactoryPortableData.placed(server, pos, envelope);
        }
        return restored;
    }
}
