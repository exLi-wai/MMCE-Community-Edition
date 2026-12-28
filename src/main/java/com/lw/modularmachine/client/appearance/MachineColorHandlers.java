package com.lw.modularmachine.client.appearance;

import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.block.ColoredStatedMachineComponentBlock;
import com.lw.modularmachine.block.mmcece.controller.ControllerBlock;
import com.lw.modularmachine.client.preview.model.ClientMachineCatalog;
import com.lw.modularmachine.client.preview.render.PreviewBlockView;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.network.appearance.MachineColorPayloads;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.event.RegisterColorHandlersEvent;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Shared block/item tint registration and authoritative component color
 * updates.
 */
public final class MachineColorHandlers {

    private MachineColorHandlers() {}

    public static void registerBlocks(RegisterColorHandlersEvent.Block event) {
        event.register(MachineColorHandlers::blockColor, colorableBlocks().toArray(Block[]::new));
    }

    public static void registerItems(RegisterColorHandlersEvent.Item event) {
        event.register(
                MachineColorHandlers::itemColor,
                colorableBlocks().stream().map(Block::asItem).distinct().toArray(Item[]::new));
        event.register(
                (stack, tintIndex) -> withOpaqueAlpha(MachineConfig.defaultCasingColor()),
                MachineRegistries.MODULARIUM_INGOT.get());
    }

    private static Set<Block> colorableBlocks() {
        var blocks = new LinkedHashSet<Block>();
        BuiltInRegistries.BLOCK.forEach(block -> {
            if (isMachineColorBlock(block)) {
                blocks.add(block);
            }
        });

        return blocks;
    }

    private static int blockColor(BlockState state, BlockAndTintGetter level, BlockPos pos, int tintIndex) {
        if (tintIndex != 0) {
            return -1;
        }
        Block block = state.getBlock();
        int previewColor = PreviewBlockView.activeMachineColor();
        boolean preview = previewColor >= 0 || level instanceof PreviewBlockView;
        if (!preview && level != null && pos != null && (!(level instanceof Level world) || world.hasChunkAt(pos)) && level.getBlockEntity(pos) instanceof MachineColorable colorable) {
            return colorable.machineColor();
        }
        if (block instanceof ControllerBlock<?> controller && controller.dedicated() != null) {
            return ClientMachineCatalog.color(controller.dedicated().machine());
        }
        if (preview && isMachineColorBlock(block)) {
            return previewColor >= 0 ? previewColor : ((PreviewBlockView) level).machineColor();
        }
        return MachineConfig.defaultCasingColor();
    }

    private static boolean isMachineColorBlock(Block block) {
        return MachineRegistries.BLOCK_CATALOG.hasMachineTint(block) || block instanceof ColoredStatedMachineComponentBlock;
    }

    private static int itemColor(ItemStack stack, int tintIndex) {
        if (tintIndex != 0) {
            return -1;
        }
        Block block = Block.byItem(stack.getItem());
        if (block instanceof ControllerBlock<?> controller && controller.dedicated() != null) {
            return withOpaqueAlpha(ClientMachineCatalog.color(controller.dedicated().machine()));
        }
        var data = stack.getOrDefault(DataComponents.BLOCK_ENTITY_DATA, CustomData.EMPTY).copyTag();
        return withOpaqueAlpha(MachineColorable.load(data));
    }

    private static int withOpaqueAlpha(int color) {
        return color | 0xFF000000;
    }

    public static void receive(MachineColorPayloads.Update update) {
        var level = Minecraft.getInstance().level;
        if (level == null || !level.dimension().location().equals(update.dimension()) || !level.hasChunkAt(update.position())) {
            return;
        }
        if (level.getBlockEntity(update.position()) instanceof MachineColorable colorable && colorable.acceptsStructureColor()) {
            colorable.setMachineColor(update.color());
        }
    }
}
