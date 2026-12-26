package com.lw.modularmachine.network.hatch;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.MenuPayloads;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;

import java.util.Objects;
import java.util.UUID;

public final class GroupInputPayloads {

    public static final MachineNetwork.Message<Status> STATUS = MachineNetwork.message(Status.class,
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "input_group_status"));
    public static final MachineNetwork.Message<Action> ACTION = MachineNetwork.message(Action.class,
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "input_group_action"));

    // The shared group (-1) and positive groups both occupy exactly four bytes.
    public static final StreamCodec<RegistryFriendlyByteBuf, Status> STATUS_CODEC = StreamCodec.composite(
            MenuPayloads.HEADER_CODEC,
            status -> new MenuPayloads(status.containerId(), status.position(), status.session()),
            ByteBufCodecs.VAR_LONG,
            Status::revision,
            ByteBufCodecs.INT,
            Status::group,
            ByteBufCodecs.VAR_INT,
            Status::preferredGroup,
            ByteBufCodecs.BOOL,
            Status::editable,
            (header, revision, group, preferredGroup, editable) -> new Status(
                    header.containerId(),
                    header.position(),
                    header.identity(),
                    revision,
                    group,
                    preferredGroup,
                    editable));
    public static final StreamCodec<RegistryFriendlyByteBuf, Action> ACTION_CODEC = StreamCodec.composite(
            MenuPayloads.HEADER_CODEC,
            action -> new MenuPayloads(action.containerId(), action.position(), action.session()),
            ByteBufCodecs.VAR_LONG,
            Action::revision,
            ByteBufCodecs.INT,
            Action::group,
            (header, revision, group) -> new Action(
                    header.containerId(),
                    header.position(),
                    header.identity(),
                    revision,
                    group));

    private GroupInputPayloads() {}

    public record Status(
                         int containerId,
                         BlockPos position,
                         UUID session,
                         long revision,
                         int group,
                         int preferredGroup,
                         boolean editable) {

        public Status {
            position = position.immutable();
            Objects.requireNonNull(session, "session");
            InputGroup.require(group);
            if (containerId < 0 || revision < 0 || preferredGroup <= 0) {
                throw new IllegalArgumentException("Invalid input group status");
            }
        }
    }

    public record Action(int containerId, BlockPos position, UUID session, long revision, int group) {

        public Action {
            position = position.immutable();
            Objects.requireNonNull(session, "session");
            InputGroup.require(group);
            if (containerId < 0 || revision < 0) {
                throw new IllegalArgumentException("Invalid input group action");
            }
        }
    }
}
