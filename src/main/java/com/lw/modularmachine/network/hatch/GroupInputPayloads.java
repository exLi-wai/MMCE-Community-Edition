package com.lw.modularmachine.network.hatch;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.lw.modularmachine.menu.hatch.GroupInputMenu;
import com.lw.modularmachine.network.MenuPayloads;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

public final class GroupInputPayloads {

    private static final CustomPacketPayload.Type<Status> STATUS = new CustomPacketPayload.Type<>(
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "input_group_status"));
    private static final CustomPacketPayload.Type<Action> ACTION = new CustomPacketPayload.Type<>(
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

    private static Consumer<Status> receiver = ignored -> {};

    private GroupInputPayloads() {}

    public record Status(
                         int containerId,
                         BlockPos position,
                         UUID session,
                         long revision,
                         int group,
                         int preferredGroup,
                         boolean editable)
            implements CustomPacketPayload {

        public Status {
            position = position.immutable();
            Objects.requireNonNull(session, "session");
            InputGroup.require(group);
            if (containerId < 0 || revision < 0 || preferredGroup <= 0) {
                throw new IllegalArgumentException("Invalid input group status");
            }
        }

        @Override
        public Type<Status> type() {
            return STATUS;
        }
    }

    public record Action(int containerId, BlockPos position, UUID session, long revision, int group)
            implements
            CustomPacketPayload {

        public Action {
            position = position.immutable();
            Objects.requireNonNull(session, "session");
            InputGroup.require(group);
            if (containerId < 0 || revision < 0) {
                throw new IllegalArgumentException("Invalid input group action");
            }
        }

        @Override
        public Type<Action> type() {
            return ACTION;
        }
    }

    public static void setClientReceiver(Consumer<Status> value) {
        receiver = Objects.requireNonNull(value, "receiver");
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1")
                .playToClient(
                        STATUS,
                        STATUS_CODEC,
                        (payload, context) -> context.enqueueWork(() -> receiver.accept(payload)))
                .playToServer(
                        ACTION,
                        ACTION_CODEC,
                        (payload, context) -> MenuPayloads
                                .dispatch(context, GroupInputMenu.class, (menu, player) -> menu.apply(player, payload)));
    }
}
