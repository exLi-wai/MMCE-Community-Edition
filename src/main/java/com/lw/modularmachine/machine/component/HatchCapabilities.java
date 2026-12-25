package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.storage.energy.EnergyAmount;
import com.lw.modularmachine.storage.energy.ExternalEnergyStorage;

import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.List;
import java.util.function.Function;

/** Capability views only delegate to the channels' guarded external accessors. */
public final class HatchCapabilities {

    private HatchCapabilities() {}

    public static <T> T resolve(MachineHatchBlockEntity hatch, ResourceType type, Function<ResourceHatchComponent, T> single, Function<List<ResourceHatchComponent>, T> combined) {
        if (hatch.definition().hasSingleChannel()) {
            var only = hatch.resources();
            return only.schemaSupported() && only.kind().resource() == type ? single.apply(only) : null;
        }
        var channels = hatch.supported(type);
        return switch (channels.size()) {
            case 0 -> null;
            case 1 -> single.apply(channels.getFirst());
            default -> combined.apply(channels);
        };
    }

    public static IItemHandler items(MachineHatchBlockEntity hatch) {
        return resolve(hatch, ResourceType.ITEM, ResourceHatchComponent::itemCapability, channels -> new Items(channels));
    }

    public static IFluidHandler fluids(MachineHatchBlockEntity hatch) {
        return resolve(hatch, ResourceType.FLUID, ResourceHatchComponent::fluids, channels -> new Fluids(channels));
    }

    public static IEnergyStorage energy(MachineHatchBlockEntity hatch) {
        return resolve(hatch, ResourceType.ENERGY, ResourceHatchComponent::energyStorage, Energy::new);
    }

    private record Items(List<ResourceHatchComponent> channels) implements IItemHandler {

        private record Slot(IItemHandler handler, int index) {}

        private Slot slot(int index) {
            if (index >= 0) {
                for (var channel : channels) {
                    var handler = channel.itemCapability();
                    int slots = channel.items().layoutSlots();
                    if (index < slots) {
                        return new Slot(handler, index);
                    }
                    index -= slots;
                }
            }
            throw new IndexOutOfBoundsException(index);
        }

        @Override
        public int getSlots() {
            int count = 0;
            for (var channel : channels) {
                count += channel.items().layoutSlots();
            }
            return count;
        }

        @Override
        public ItemStack getStackInSlot(int index) {
            var slot = slot(index);
            return slot.handler().getStackInSlot(slot.index());
        }

        @Override
        public int getSlotLimit(int index) {
            var slot = slot(index);
            return slot.handler().getSlotLimit(slot.index());
        }

        @Override
        public boolean isItemValid(int index, ItemStack stack) {
            var slot = slot(index);
            return slot.handler().isItemValid(slot.index(), stack);
        }

        @Override
        public ItemStack insertItem(int index, ItemStack stack, boolean simulate) {
            var slot = slot(index);
            return slot.handler().insertItem(slot.index(), stack, simulate);
        }

        @Override
        public ItemStack extractItem(int index, int amount, boolean simulate) {
            var slot = slot(index);
            return slot.handler().extractItem(slot.index(), amount, simulate);
        }
    }

    // Ordinary channels have a single tank. Network rows cannot be combined.
    private record Fluids(List<ResourceHatchComponent> channels) implements IFluidHandler {

        @Override
        public int getTanks() {
            return channels.size();
        }

        @Override
        public FluidStack getFluidInTank(int tank) {
            return channels.get(tank).fluids().getFluidInTank(0);
        }

        @Override
        public int getTankCapacity(int tank) {
            return channels.get(tank).fluids().getTankCapacity(0);
        }

        @Override
        public boolean isFluidValid(int tank, FluidStack stack) {
            var channel = channels.get(tank);
            return channel.kind().isInput() && channel.fluids().isFluidValid(0, stack);
        }

        @Override
        public int fill(FluidStack stack, FluidAction action) {
            int filled = 0;
            for (var channel : channels) {
                if (filled >= stack.getAmount()) {
                    break;
                }
                filled += channel.fluids().fill(stack.copyWithAmount(stack.getAmount() - filled), action);
            }
            return filled;
        }

        @Override
        public FluidStack drain(FluidStack stack, FluidAction action) {
            int drained = 0;
            for (var channel : channels) {
                if (drained >= stack.getAmount()) {
                    break;
                }
                drained += channel.fluids().drain(stack.copyWithAmount(stack.getAmount() - drained), action).getAmount();
            }
            return drained == 0 ? FluidStack.EMPTY : stack.copyWithAmount(drained);
        }

        @Override
        public FluidStack drain(int amount, FluidAction action) {
            for (var channel : channels) {
                var candidate = channel.fluids().drain(amount, FluidAction.SIMULATE);
                if (!candidate.isEmpty()) {
                    return drain(candidate.copyWithAmount(amount), action);
                }
            }
            return FluidStack.EMPTY;
        }
    }

    public record Energy(List<ResourceHatchComponent> channels) implements IEnergyStorage, ExternalEnergyStorage {

        @Override
        public EnergyAmount exactStored() {
            var total = EnergyAmount.of(0);
            for (var channel : channels) {
                total = total.add(channel.energy().exactStored());
            }
            return total;
        }

        @Override
        public long stored() {
            return exactStored().floorLong();
        }

        @Override
        public long capacity() {
            long total = 0;
            for (var channel : channels) {
                total += Math.min(Long.MAX_VALUE - total, channel.energy().capacity());
            }
            return total;
        }

        @Override
        public int getEnergyStored() {
            return (int) Math.min(Integer.MAX_VALUE, stored());
        }

        @Override
        public int getMaxEnergyStored() {
            return (int) Math.min(Integer.MAX_VALUE, capacity());
        }

        @Override
        public boolean canReceive() {
            return channels.stream().anyMatch(c -> c.energy().canReceive());
        }

        @Override
        public EnergyAmount receiveEnergyAmount(EnergyAmount amount, boolean simulate) {
            var remaining = amount;
            for (var channel : channels) {
                if (remaining.isZero()) {
                    break;
                }
                remaining = remaining.subtract(channel.energy().receiveEnergyAmount(remaining, simulate));
            }
            return amount.subtract(remaining);
        }

        @Override
        public long receiveEnergy(long amount, boolean simulate) {
            long moved = 0;
            for (var channel : channels) {
                if (moved >= amount) {
                    break;
                }
                moved += channel.energy().receiveEnergy(amount - moved, simulate);
            }
            return moved;
        }

        @Override
        public int receiveEnergy(int amount, boolean simulate) {
            return (int) receiveEnergy((long) amount, simulate);
        }

        @Override
        public boolean canExtract() {
            return channels.stream().anyMatch(c -> c.energy().canExtract());
        }

        @Override
        public EnergyAmount extractEnergyAmount(EnergyAmount amount, boolean simulate) {
            var remaining = amount;
            for (var channel : channels) {
                if (remaining.isZero()) {
                    break;
                }
                remaining = remaining.subtract(channel.energy().extractEnergyAmount(remaining, simulate));
            }
            return amount.subtract(remaining);
        }

        @Override
        public long extractEnergy(long amount, boolean simulate) {
            long moved = 0;
            for (var channel : channels) {
                if (moved >= amount) {
                    break;
                }
                moved += channel.energy().extractEnergy(amount - moved, simulate);
            }
            return moved;
        }

        @Override
        public int extractEnergy(int amount, boolean simulate) {
            return (int) extractEnergy((long) amount, simulate);
        }
    }
}
