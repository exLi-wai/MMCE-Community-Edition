package com.lw.modularmachine.network.machine;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.MenuPayloads;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;

import java.util.Objects;
import java.util.UUID;

public final class ParallelControllerPayloads {

    public static final MachineNetwork.Message<Status> STATUS = MachineNetwork.message(Status.class,
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "parallel_status"));
    public static final MachineNetwork.Message<Action> ACTION = MachineNetwork.message(Action.class,
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "parallel_action"));

    public static final StreamCodec<RegistryFriendlyByteBuf, Status> STATUS_CODEC = StreamCodec.composite(
            MenuPayloads.HEADER_CODEC,
            status -> new MenuPayloads(status.containerId(), status.position(), status.instance()),
            ByteBufCodecs.VAR_LONG,
            Status::revision,
            ByteBufCodecs.VAR_INT,
            Status::maximum,
            ByteBufCodecs.VAR_INT,
            Status::value,
            ByteBufCodecs.BOOL,
            Status::editable,
            (header, revision, maximum, value, editable) -> new Status(
                    header.containerId(),
                    header.position(),
                    header.identity(),
                    revision,
                    maximum,
                    value,
                    editable));
    public static final StreamCodec<RegistryFriendlyByteBuf, Action> ACTION_CODEC = StreamCodec.composite(
            MenuPayloads.HEADER_CODEC,
            action -> new MenuPayloads(action.containerId(), action.position(), action.instance()),
            ByteBufCodecs.VAR_LONG,
            Action::revision,
            ByteBufCodecs.VAR_INT,
            Action::maximum,
            ByteBufCodecs.VAR_INT,
            Action::value,
            (header, revision, maximum, value) -> new Action(
                    header.containerId(),
                    header.position(),
                    header.identity(),
                    revision,
                    maximum,
                    value));

    private ParallelControllerPayloads() {}

    public record Status(
                         int containerId,
                         BlockPos position,
                         UUID instance,
                         long revision,
                         int maximum,
                         int value,
                         boolean editable) {

        public Status {
            position = position.immutable();
            Objects.requireNonNull(instance, "instance");
            if (containerId < 0 || revision < 0 || maximum < 1 || value < 0 || value > maximum) {
                throw new IllegalArgumentException("Invalid parallel status");
            }
        }
    }

    public record Action(int containerId, BlockPos position, UUID instance, long revision, int maximum, int value) {

        public Action {
            position = position.immutable();
            Objects.requireNonNull(instance, "instance");
            if (containerId < 0 || revision < 0 || maximum < 1 || value < 0 || value > maximum) {
                throw new IllegalArgumentException("Invalid parallel action");
            }
        }
    }
}
