package com.lw.modularmachine.block.mmcece;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.block.HatchBlock;
import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.machine.component.HatchBlockVariants;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.HatchSpec;
import com.lw.modularmachine.machine.component.HatchTier;
import com.lw.modularmachine.menu.hatch.HatchMenuHost;
import com.lw.modularmachine.util.minecraft.energy.EnergyDisplay;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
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

public final class MachineHatchBlock extends MMBaseBlock<MachineHatchBlockEntity> implements HatchBlock {

    private static final Map<ResourceType, BiConsumer<HatchSpec, List<Component>>> TOOLTIPS = Map.of(
            ResourceType.ITEM,
            MachineHatchBlock::appendItemTooltip,
            ResourceType.FLUID,
            MachineHatchBlock::appendFluidTooltip,
            ResourceType.ENERGY,
            MachineHatchBlock::appendEnergyTooltip,
            ResourceType.CHEMICAL,
            MachineHatchBlock::appendChemicalTooltip);
    private final HatchDefinition definition;
    private final boolean legacyAliases;

    public MachineHatchBlock(Properties properties, HatchKind kind, HatchTier tier) {
        this(properties, new HatchSpec(kind, tier, false));
    }

    public MachineHatchBlock(Properties properties, HatchSpec spec) {
        this(properties, HatchDefinition.single(HatchBlockVariants.tierPath(spec.kind(), spec.tier()), spec));
    }

    public MachineHatchBlock(Properties properties, HatchDefinition definition) {
        this(properties, definition, true);
    }

    private MachineHatchBlock(Properties properties, HatchDefinition definition, boolean legacyAliases) {
        super(properties);
        if (definition.channels().stream().anyMatch(channel -> channel.spec().network())) {
            throw new IllegalArgumentException("Network channels require a network block");
        }
        this.definition = definition;
        this.legacyAliases = legacyAliases;
    }

    public static MachineHatchBlock external(Properties properties, HatchDefinition definition) {
        return new MachineHatchBlock(properties, definition, false);
    }

    @Override
    public boolean matchesAlias(HatchKind alias) {
        return legacyAliases && HatchBlock.super.matchesAlias(alias);
    }

    @Override
    public String selectionId(ResourceLocation blockId) {
        return legacyAliases ? HatchBlock.super.selectionId(blockId) : blockId.toString();
    }

    private boolean hasResource(ResourceType type) {
        return definition.channels().stream().anyMatch(channel -> channel.spec().kind().resource() == type);
    }

    @Override
    protected boolean hasAnalogOutputSignal(BlockState state) {
        return definition.channels().stream().anyMatch(channel -> channel.spec().kind().resource() != ResourceType.CHEMICAL);
    }

    @Override
    protected int getAnalogOutputSignal(BlockState state, Level level, BlockPos pos) {
        if (hasAnalogOutputSignal(state)) {
            var hatch = getBlockEntity(level, pos);
            return hatch == null ? 0 : hatch.comparatorSignal();
        }
        return 0;
    }

    @Override
    public HatchDefinition hatchDefinition() {
        return definition;
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        for (var channel : definition.channels()) {
            var spec = channel.spec();
            TOOLTIPS.get(spec.kind().resource()).accept(spec, tooltip);
        }
    }

    private static void appendItemTooltip(HatchSpec spec, List<Component> tooltip) {
        int slots = spec.itemSlots();
        tooltip.add(Component.translatable(slots == 1 ? "tooltip.mmcece.item_bus.slot" : "tooltip.mmcece.item_bus.slots", slots).withStyle(ChatFormatting.GRAY));
        appendInputGroupTooltip(spec, tooltip);
    }

    private static void appendFluidTooltip(HatchSpec spec, List<Component> tooltip) {
        tooltip.add(Component.translatable("tooltip.mmcece.fluid_hatch.capacity", spec.fluidCapacity()).withStyle(ChatFormatting.GRAY));
        appendInputGroupTooltip(spec, tooltip);
    }

    private static void appendEnergyTooltip(HatchSpec spec, List<Component> tooltip) {
        long capacity = spec.energyCapacity();
        long transfer = spec.energyTransfer();
        for (var unit : EnergyDisplay.hatchTooltipUnits()) {
            String suffix = unit.converted() ? "_converted" : "_unit";
            tooltip.add(Component.translatable(
                    "tooltip.mmcece.energy_hatch.capacity" + suffix,
                    EnergyDisplay.format(capacity, unit),
                    unit.component()).withStyle(ChatFormatting.GRAY));
            tooltip.add(Component.translatable(
                    (spec.kind().isInput() ? "tooltip.mmcece.energy_hatch.input" : "tooltip.mmcece.energy_hatch.output") + suffix,
                    EnergyDisplay.format(transfer, unit),
                    unit.component()).withStyle(ChatFormatting.GRAY));
        }
    }

    private static void appendChemicalTooltip(HatchSpec spec, List<Component> tooltip) {
        tooltip.add(Component.translatable("tooltip.mmcece.chemical_hatch.capacity", spec.chemicalCapacity()).withStyle(ChatFormatting.GRAY));
        appendInputGroupTooltip(spec, tooltip);
    }

    private static void appendInputGroupTooltip(HatchSpec spec, List<Component> tooltip) {
        if (spec.kind().isInput()) {
            tooltip.add(Component.translatable("tooltip.mmcece.input_group").withStyle(ChatFormatting.GRAY));
        }
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        return HatchMenuHost.openFromBlock(this, level, pos, player);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        if (!player.isSecondaryUseActive() && hasResource(ResourceType.CHEMICAL) && ChemicalPlatform.hasContainer(stack)) {
            if (level.isClientSide) {
                return ItemInteractionResult.SUCCESS;
            }
            var hatch = getBlockEntity(level, pos);
            if (hatch != null) {
                for (var target : hatch.supported(ResourceType.CHEMICAL)) {
                    if (ChemicalPlatform.interact(player, hand, target)) {
                        return ItemInteractionResult.CONSUME;
                    }
                }
            }
        }
        if (!player.isSecondaryUseActive() && hasResource(ResourceType.FLUID) && FluidUtil.getFluidHandler(stack).isPresent()) {
            if (level.isClientSide) {
                return ItemInteractionResult.SUCCESS;
            }
            var hatch = getBlockEntity(level, pos);
            if (hatch != null) {
                for (var target : hatch.supported(ResourceType.FLUID)) {
                    if (target.fluids().interact(player, hand)) {
                        return ItemInteractionResult.CONSUME;
                    }
                }
            }
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock()) && !isMoving && !level.isClientSide && hasResource(ResourceType.ITEM)) {
            var hatch = getBlockEntity(level, pos);
            if (hatch != null) {
                for (var target : hatch.supported(ResourceType.ITEM)) {
                    for (int slot = 0; slot < target.inventory().getSlots(); slot++) {
                        ItemStack stack = target.inventory().getStackInSlot(slot);
                        if (!stack.isEmpty()) {
                            target.inventory().setStackInSlot(slot, ItemStack.EMPTY);
                            popResource(level, pos, stack);
                        }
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
