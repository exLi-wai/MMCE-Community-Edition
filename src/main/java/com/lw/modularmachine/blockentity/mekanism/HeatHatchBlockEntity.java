package com.lw.modularmachine.blockentity.mekanism;

import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.blockentity.ServerTicking;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.appearance.MachineColorState;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.machine.recipe.resource.buffered.RecipeBufferComponent;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

import mekanism.api.heat.HeatAPI;
import mekanism.api.heat.IHeatHandler;
import mekanism.common.capabilities.Capabilities;

public final class HeatHatchBlockEntity extends MMBaseBlockEntity implements MachineColorable, RecipeBufferComponent.Host, IHeatHandler, ServerTicking {

    private final RecipeBufferComponent buffer;
    private final MachineColorState colorState = addComponent(new MachineColorState(this));

    @Override
    public MachineColorable.Tint machineTint() {
        return colorState.tint();
    }

    @Override
    public RecipeBufferComponent recipeBuffer() {
        return buffer;
    }

    private static final int UNITS_PER_HEAT = 1_000;
    private static final double HEAT_CAPACITY = 1;
    private static final double INVERSE_CONDUCTION = 5;
    private final boolean input;

    public HeatHatchBlockEntity(BlockPos position, BlockState state) {
        super(MachineRegistries.HEAT_ENTITY.get(), position, state, ClientSync.VISUAL);
        buffer = addComponent(
                new RecipeBufferComponent(
                        this,
                        MachineConfig.heatHatchCapacity(),
                        "mekanism_heat",
                        state.is(MachineRegistries.HEAT_INPUT.get()),
                        Long.MAX_VALUE,
                        null));
        input = state.is(MachineRegistries.HEAT_INPUT.get());
    }

    @Override
    public int getHeatCapacitorCount() {
        return 1;
    }

    @Override
    public double getTemperature(int capacitor) {
        return HeatAPI.getAmbientTemp(level, worldPosition) + buffer.stored() / (HEAT_CAPACITY * UNITS_PER_HEAT);
    }

    @Override
    public double getInverseConduction(int capacitor) {
        return INVERSE_CONDUCTION;
    }

    @Override
    public double getHeatCapacity(int capacitor) {
        return HEAT_CAPACITY;
    }

    @Override
    public void handleHeat(int capacitor, double transfer) {
        exchangeHeat(transfer);
    }

    private long exchangeHeat(double transfer) {
        if (!Double.isFinite(transfer) || transfer == 0 || !buffer.live() || RecipeLifecyclePublisher.isDispatching()) {
            return 0;
        }
        long requested = (long) (Math.abs(transfer) * UNITS_PER_HEAT);
        return exchangeHeat(requested, transfer > 0);
    }

    private long exchangeHeat(long requested, boolean adding) {
        long amount = Math.min(requested, adding ? buffer.space() : buffer.available());
        if (amount == 0) {
            return 0;
        }
        if (adding && input) {
            return buffer.receive(amount, false);
        }
        if (!adding && !input) {
            return buffer.extract(amount);
        }
        try (var lease = buffer.acquire()) {
            if (!(adding ? lease.insertExact(amount) : lease.extractExact(amount))) {
                return 0;
            }
            lease.resolve(true);
        }
        setChanged();
        return amount;
    }

    @Override
    public void serverTick() {
        if (input || !buffer.live() || buffer.available() == 0 || RecipeLifecyclePublisher.isDispatching()) {
            return;
        }
        for (var direction : Direction.values()) {
            var position = worldPosition.relative(direction);
            if (!level.hasChunkAt(position)) {
                continue;
            }
            var target = level.getCapability(Capabilities.HEAT, position, direction.getOpposite());
            if (target != null && target != this && target.getHeatCapacitorCount() > 0) {
                conductTo(target);
            }
        }
    }

    private void conductTo(IHeatHandler target) {
        double difference = getTemperature(0) - target.getTotalTemperature();
        double transfer = difference / (INVERSE_CONDUCTION + target.getTotalInverseConduction());
        if (!Double.isFinite(transfer) || transfer <= 0) {
            return;
        }
        long requested = (long) (transfer * UNITS_PER_HEAT);
        if (requested == 0 && target instanceof HeatHatchBlockEntity other && other.input) {
            requested = 1;
        }
        long offered = Math.min(buffer.available(), requested);
        if (offered <= 0) {
            return;
        }
        if (target instanceof HeatHatchBlockEntity other) {
            buffer.extract(other.exchangeHeat(offered, true));
        } else {
            long sent = buffer.extract(offered);
            if (sent > 0) {
                target.handleHeat(sent / (double) UNITS_PER_HEAT);
            }
        }
    }
}
