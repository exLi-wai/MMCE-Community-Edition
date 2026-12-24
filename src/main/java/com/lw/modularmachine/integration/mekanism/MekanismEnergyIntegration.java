package com.lw.modularmachine.integration.mekanism;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.registry.MachineCapabilities;
import com.lw.modularmachine.storage.energy.EnergyAmount;
import com.lw.modularmachine.storage.energy.EnergyTransferTarget;
import com.lw.modularmachine.storage.energy.ExternalEnergyStorage;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

import mekanism.api.Action;
import mekanism.api.energy.IEnergyConversionHelper;
import mekanism.api.energy.IStrictEnergyHandler;
import mekanism.common.capabilities.Capabilities;
import mekanism.common.config.MekanismConfig;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.math.BigInteger;

/** Internal native Joule bridge. Entered only after the Mekanism Mods gate. */
public final class MekanismEnergyIntegration {

    private MekanismEnergyIntegration() {}

    public static void registerCapabilities(RegisterCapabilitiesEvent event) {
        MachineCapabilities.registerPort(event, Capabilities.STRICT_ENERGY.block(), ResourceType.ENERGY, resources -> new PortStorage(resources.energyStorage()));
    }

    public static @Nullable EnergyTransferTarget find(Level level, BlockPos pos, Direction side) {
        // An unavailable conversion excludes this protocol before selection. Once
        // selected, a refusal or zero transfer still must not trigger another protocol.
        if (joule() == null) {
            return null;
        }
        var storage = level.getCapability(Capabilities.STRICT_ENERGY.block(), pos, side);
        return storage == null ? null : new NeighborStorage(storage);
    }

    /** One exact FE value per Joule, captured once for an entire operation. */
    private static @Nullable EnergyAmount joule() {
        if (!MekanismConfig.general.getConfigSpec().isLoaded()) {
            return null;
        }
        var conversion = IEnergyConversionHelper.INSTANCE.feConversion();
        double rate = conversion.getConversion();
        if (!conversion.isEnabled() || !Double.isFinite(rate) || rate <= 0) {
            return null;
        }
        return jouleAtRate(rate);
    }

    static EnergyAmount jouleAtRate(double rate) {
        if (!Double.isFinite(rate) || rate <= 0) {
            throw new IllegalArgumentException("Invalid Mekanism FE conversion rate");
        }
        // Use the configured decimal, never multiply a long through double.
        BigDecimal decimal = BigDecimal.valueOf(rate).stripTrailingZeros();
        BigInteger numerator = decimal.unscaledValue();
        BigInteger denominator = BigInteger.ONE;
        if (decimal.scale() < 0) {
            numerator = numerator.multiply(BigInteger.TEN.pow(-decimal.scale()));
        } else {
            denominator = BigInteger.TEN.pow(decimal.scale());
        }
        return new EnergyAmount(denominator, numerator);
    }

    private record PortStorage(ExternalEnergyStorage storage) implements IStrictEnergyHandler {

        @Override
        public int getEnergyContainerCount() {
            return 1;
        }

        @Override
        public long getEnergy(int container) {
            var unit = joule();
            return container == 0 && unit != null ? storage.exactStored().toUnitsFloor(unit) : 0;
        }

        @Override
        public void setEnergy(int container, long energy) {
            throw new UnsupportedOperationException("Use energy insertion/extraction with the shared transfer allowance");
        }

        @Override
        public long getMaxEnergy(int container) {
            var unit = joule();
            return container == 0 && unit != null ? EnergyAmount.of(storage.capacity()).toUnitsFloor(unit) : 0;
        }

        @Override
        public long getNeededEnergy(int container) {
            var unit = joule();
            if (container != 0 || unit == null || !storage.canReceive()) {
                return 0;
            }
            var maximum = EnergyAmount.of(storage.capacity());
            return maximum.subtract(storage.exactStored().min(maximum)).toUnitsFloor(unit);
        }

        @Override
        public long insertEnergy(int container, long amount, Action action) {
            var unit = joule();
            if (container != 0 || amount <= 0 || unit == null || !storage.canReceive()) {
                return amount;
            }
            return amount - move(storage, amount, unit, action, true);
        }

        @Override
        public long extractEnergy(int container, long amount, Action action) {
            var unit = joule();
            if (container != 0 || amount <= 0 || unit == null || !storage.canExtract()) {
                return 0;
            }
            return move(storage, amount, unit, action, false);
        }
    }

    private static long move(ExternalEnergyStorage storage, long amount, EnergyAmount unit, Action action, boolean receive) {
        var requested = unit.times(amount);
        var available = receive ? storage.receiveEnergyAmount(requested, true) : storage
                .extractEnergyAmount(requested, true);
        long joules = available.toUnitsFloor(unit);
        if (joules == 0 || action == Action.SIMULATE) {
            return joules;
        }
        var exact = unit.times(joules);
        var moved = receive ? storage.receiveEnergyAmount(exact, false) : storage.extractEnergyAmount(exact, false);
        if (!moved.equals(exact)) {
            throw new IllegalStateException("Mekanism energy allowance changed during insertion/extraction");
        }
        return joules;
    }

    private record NeighborStorage(IStrictEnergyHandler storage) implements EnergyTransferTarget {

        @Override
        public EnergyAmount receiveEnergyAmount(EnergyAmount amount, boolean simulate) {
            var unit = joule();
            if (unit == null) {
                return EnergyAmount.ZERO;
            }
            long requested = amount.toUnitsFloor(unit);
            if (requested == 0) {
                return EnergyAmount.ZERO;
            }
            long remainder = storage.insertEnergy(requested, simulate ? Action.SIMULATE : Action.EXECUTE);
            if (remainder < 0 || remainder > requested) {
                throw new IllegalStateException("Invalid Mekanism insertion remainder");
            }
            return unit.times(requested - remainder);
        }

        @Override
        public EnergyAmount extractEnergyAmount(EnergyAmount amount, boolean simulate) {
            var unit = joule();
            if (unit == null) {
                return EnergyAmount.ZERO;
            }
            long requested = amount.toUnitsFloor(unit);
            if (requested == 0) {
                return EnergyAmount.ZERO;
            }
            long extracted = storage.extractEnergy(requested, simulate ? Action.SIMULATE : Action.EXECUTE);
            if (extracted < 0 || extracted > requested) {
                throw new IllegalStateException("Invalid Mekanism extraction amount");
            }
            return unit.times(extracted);
        }

        @Override
        public boolean canReceive() {
            return true;
        }

        @Override
        public boolean canExtract() {
            return true;
        }
    }
}
