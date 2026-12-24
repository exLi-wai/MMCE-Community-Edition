package com.lw.modularmachine.block.mmcece;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.block.PortBlock;
import com.lw.modularmachine.blockentity.mmcece.MachinePortBlockEntity;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.machine.component.HatchTier;
import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.component.PortSpec;
import com.lw.modularmachine.menu.port.PortMenuHost;
import com.lw.modularmachine.util.minecraft.energy.EnergyDisplay;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.neoforge.fluids.FluidUtil;

import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

public final class MachinePortBlock extends MMBaseBlock<MachinePortBlockEntity> implements PortBlock {

    private static final Map<ResourceType, BiConsumer<MachinePortBlock, List<Component>>> TOOLTIPS = Map.of(
            ResourceType.ITEM,
            MachinePortBlock::appendItemTooltip,
            ResourceType.FLUID,
            MachinePortBlock::appendFluidTooltip,
            ResourceType.ENERGY,
            MachinePortBlock::appendEnergyTooltip,
            ResourceType.CHEMICAL,
            MachinePortBlock::appendChemicalTooltip);
    private final PortSpec spec;

    public MachinePortBlock(Properties properties, PortKind kind, HatchTier tier) {
        super(properties);
        spec = new PortSpec(kind, tier, false);
    }

    @Override
    protected boolean hasAnalogOutputSignal(BlockState state) {
        return kind().resource() == ResourceType.ITEM || kind().resource() == ResourceType.FLUID || kind().resource() == ResourceType.ENERGY;
    }

    @Override
    protected int getAnalogOutputSignal(BlockState state, Level level, BlockPos pos) {
        if (hasAnalogOutputSignal(state)) {
            var port = getBlockEntity(level, pos);
            return port == null ? 0 : port.resources().comparatorSignal();
        }
        return 0;
    }

    @Override
    public PortSpec spec() {
        return spec;
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        var writer = TOOLTIPS.get(kind().resource());
        if (writer == null) {
            tooltip.add(Component.literal(kind().resource().id().toString()).withStyle(ChatFormatting.GRAY));
            return;
        }
        writer.accept(this, tooltip);
    }

    private void appendItemTooltip(List<Component> tooltip) {
        int slots = spec.itemSlots();
        tooltip.add(Component.translatable(slots == 1 ? "tooltip.mmcece.item_bus.slot" : "tooltip.mmcece.item_bus.slots", slots).withStyle(ChatFormatting.GRAY));
        appendInputGroupTooltip(tooltip);
    }

    private void appendFluidTooltip(List<Component> tooltip) {
        tooltip.add(Component.translatable("tooltip.mmcece.fluid_hatch.capacity", spec.fluidCapacity()).withStyle(ChatFormatting.GRAY));
        appendInputGroupTooltip(tooltip);
    }

    private void appendEnergyTooltip(List<Component> tooltip) {
        long capacity = spec.energyCapacity();
        long transfer = spec.energyTransfer();
        for (var unit : EnergyDisplay.hatchTooltipUnits()) {
            String suffix = unit.converted() ? "_converted" : "_unit";
            tooltip.add(Component.translatable(
                    "tooltip.mmcece.energy_hatch.capacity" + suffix,
                    EnergyDisplay.format(capacity, unit),
                    unit.component()).withStyle(ChatFormatting.GRAY));
            tooltip.add(Component.translatable(
                    (kind().isInput() ? "tooltip.mmcece.energy_hatch.input" : "tooltip.mmcece.energy_hatch.output") + suffix,
                    EnergyDisplay.format(transfer, unit),
                    unit.component()).withStyle(ChatFormatting.GRAY));
        }
    }

    private void appendChemicalTooltip(List<Component> tooltip) {
        tooltip.add(Component.translatable("tooltip.mmcece.chemical_hatch.capacity", spec.chemicalCapacity()).withStyle(ChatFormatting.GRAY));
        appendInputGroupTooltip(tooltip);
    }

    private void appendInputGroupTooltip(List<Component> tooltip) {
        if (kind().isInput()) {
            tooltip.add(Component.translatable("tooltip.mmcece.input_group").withStyle(ChatFormatting.GRAY));
        }
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        return PortMenuHost.openFromBlock(this, level, pos, player);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        if (!player.isSecondaryUseActive() && kind().resource() == ResourceType.CHEMICAL && ChemicalPlatform.hasContainer(stack)) {
            if (level.isClientSide) {
                return ItemInteractionResult.SUCCESS;
            }
            var port = getBlockEntity(level, pos);
            if (port != null && port.resources().schemaSupported() && ChemicalPlatform.interact(player, hand, port)) {
                return ItemInteractionResult.CONSUME;
            }
        }
        if (!player.isSecondaryUseActive() && kind().resource() == ResourceType.FLUID && FluidUtil.getFluidHandler(stack).isPresent()) {
            if (level.isClientSide) {
                return ItemInteractionResult.SUCCESS;
            }
            var port = getBlockEntity(level, pos);
            if (port != null && port.resources().schemaSupported() && port.resources().fluids().interact(player, hand)) {
                return ItemInteractionResult.CONSUME;
            }
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock()) && !isMoving && !level.isClientSide && kind().resource() == ResourceType.ITEM) {
            var port = getBlockEntity(level, pos);
            if (port != null && port.resources().schemaSupported()) {
                for (int slot = 0; slot < port.resources().inventory().getSlots(); slot++) {
                    ItemStack stack = port.resources().inventory().getStackInSlot(slot);
                    if (!stack.isEmpty()) {
                        port.resources().inventory().setStackInSlot(slot, ItemStack.EMPTY);
                        popResource(level, pos, stack);
                    }
                }
            }
        }
        super.onRemove(state, level, pos, newState, isMoving);
        if (!level.isClientSide && !state.is(newState.getBlock()) && hasAnalogOutputSignal(state)) {
            level.updateNeighbourForOutputSignal(pos, this);
        }
    }
}
