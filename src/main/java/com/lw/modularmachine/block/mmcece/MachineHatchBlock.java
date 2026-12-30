package com.lw.modularmachine.block.mmcece;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.block.HatchBlock;
import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.HatchResourceAccess;
import com.lw.modularmachine.machine.component.HatchSpec;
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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class MachineHatchBlock extends MMBaseBlock<MachineHatchBlockEntity> implements HatchBlock {

    @FunctionalInterface
    private interface ChannelTooltip {

        void append(HatchSpec spec, int count, List<Component> lines);
    }

    private static final Map<ResourceType, ChannelTooltip> TOOLTIPS = Map.of(
            ResourceType.ITEM,
            MachineHatchBlock::appendItemTooltip,
            ResourceType.FLUID,
            MachineHatchBlock::appendFluidTooltip,
            ResourceType.ENERGY,
            MachineHatchBlock::appendEnergyTooltip,
            ResourceType.CHEMICAL,
            MachineHatchBlock::appendChemicalTooltip);
    private final HatchDefinition definition;
    private final boolean aliasesEnabled;
    private final boolean analogOutput;
    private final HatchResourceAccess.Containers containers;

    public MachineHatchBlock(Properties properties, HatchDefinition definition) {
        this(properties, definition, true);
    }

    private MachineHatchBlock(Properties properties, HatchDefinition definition, boolean aliasesEnabled) {
        super(properties);
        if (definition.channels().stream().anyMatch(channel -> channel.spec().network())) {
            throw new IllegalArgumentException("Network channels require a network block");
        }
        this.definition = definition;
        analogOutput = definition.channels().stream().anyMatch(channel -> channel.spec().supportsComparator());
        containers = new HatchResourceAccess.Containers(definition);
        this.aliasesEnabled = aliasesEnabled;
    }

    public static MachineHatchBlock registered(Properties properties, HatchDefinition definition, boolean aliasesEnabled) {
        return new MachineHatchBlock(properties, definition, aliasesEnabled);
    }

    public static MachineHatchBlock external(Properties properties, HatchDefinition definition) {
        return new MachineHatchBlock(properties, definition, !definition.hasSingleChannel());
    }

    @Override
    public boolean matchesAlias(HatchKind alias) {
        return aliasesEnabled && HatchBlock.super.matchesAlias(alias);
    }

    @Override
    public String selectionId(ResourceLocation blockId) {
        return aliasesEnabled ? HatchBlock.super.selectionId(blockId) : blockId.toString();
    }

    @Override
    protected boolean hasAnalogOutputSignal(BlockState state) {
        return analogOutput;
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

    public List<Component> registrationTooltipLines(ItemStack stack) {
        var tooltip = new ArrayList<Component>();
        for (var group : definition.displayGroups().values()) {
            var spec = group.getFirst().spec();
            TOOLTIPS.get(spec.kind().resource()).append(spec, group.size(), tooltip);
        }
        if (definition.supportsInputGroup()) {
            tooltip.add(Component.translatable("tooltip.mmcece.input_group").withStyle(ChatFormatting.GRAY));
        }
        return List.copyOf(tooltip);
    }

    private static Object perSlot(int count, Object value) {
        return count == 1 ? value : count + " × " + value;
    }

    private static void appendItemTooltip(HatchSpec spec, int count, List<Component> tooltip) {
        int slots = spec.itemSlots();
        if (spec.itemSlotLimit() < 64) {
            tooltip.add(Component.translatable("tooltip.mmcece.item_bus.limited", slots, spec.itemSlotLimit()).withStyle(ChatFormatting.GRAY));
            return;
        }
        tooltip.add(Component.translatable(slots == 1 ? "tooltip.mmcece.item_bus.slot" : "tooltip.mmcece.item_bus.slots", slots).withStyle(ChatFormatting.GRAY));
    }

    private static void appendFluidTooltip(HatchSpec spec, int count, List<Component> tooltip) {
        tooltip.add(Component.translatable("tooltip.mmcece.fluid_hatch.capacity", perSlot(count, spec.fluidCapacity())).withStyle(ChatFormatting.GRAY));
    }

    private static void appendEnergyTooltip(HatchSpec spec, int count, List<Component> tooltip) {
        long capacity = spec.energyCapacity();
        long transfer = spec.energyTransfer();
        for (var unit : EnergyDisplay.hatchTooltipUnits()) {
            String suffix = unit.converted() ? "_converted" : "_unit";
            tooltip.add(Component.translatable(
                    "tooltip.mmcece.energy_hatch.capacity" + suffix,
                    perSlot(count, EnergyDisplay.format(capacity, unit)),
                    unit.component()).withStyle(ChatFormatting.GRAY));
            tooltip.add(Component.translatable(
                    (spec.kind().isInput() ? "tooltip.mmcece.energy_hatch.input" : "tooltip.mmcece.energy_hatch.output") + suffix,
                    perSlot(count, EnergyDisplay.format(transfer, unit)),
                    unit.component()).withStyle(ChatFormatting.GRAY));
        }
    }

    private static void appendChemicalTooltip(HatchSpec spec, int count, List<Component> tooltip) {
        tooltip.add(Component.translatable("tooltip.mmcece.chemical_hatch.capacity", perSlot(count, spec.chemicalCapacity())).withStyle(ChatFormatting.GRAY));
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        return HatchMenuHost.openFromBlock(this, level, pos, player);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        if (player.isSecondaryUseActive()) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (level.isClientSide) {
            return containers.accepts(stack) ? ItemInteractionResult.SUCCESS : ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        var hatch = getBlockEntity(level, pos);
        return hatch != null && containers.interact(hatch, player, hand) ? ItemInteractionResult.CONSUME : ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock()) && !isMoving && !level.isClientSide) {
            var hatch = getBlockEntity(level, pos);
            if (hatch != null && hatch.getBlockState().is(this)) {
                var origin = pos.immutable();
                hatch.dropContents(stack -> popResource(level, origin, stack));
            }
        }
        super.onRemove(state, level, pos, newState, isMoving);
        if (!level.isClientSide && !state.is(newState.getBlock()) && hasAnalogOutputSignal(state)) {
            level.updateNeighbourForOutputSignal(pos, this);
        }
    }
}
