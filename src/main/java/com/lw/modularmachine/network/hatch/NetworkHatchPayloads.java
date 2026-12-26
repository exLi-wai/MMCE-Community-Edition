package com.lw.modularmachine.network.hatch;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.component.HatchSpec;
import com.lw.modularmachine.machine.network.NetworkHatchRecipePlan.Target;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.machine.network.NetworkHatchSnapshot;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.MenuPayloads;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Independent network-hatch protocol; clients submit configuration intentions
 * only.
 */
public final class NetworkHatchPayloads {

    public static final MachineNetwork.Message<Status> STATUS = MachineNetwork.message(Status.class,
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "network_port_status"));
    public static final MachineNetwork.Message<Action> ACTION = MachineNetwork.message(Action.class,
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "network_port_action"));
    public static final MachineNetwork.Message<GhostAction> GHOST_ACTION = MachineNetwork.message(GhostAction.class,
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "network_port_ghost_action"));
    public static final MachineNetwork.Message<RecipeAction> RECIPE_ACTION = MachineNetwork.message(RecipeAction.class,
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "network_port_recipe_action"));
    public static final MachineNetwork.Message<RecipeResult> RECIPE_RESULT = MachineNetwork.message(RecipeResult.class,
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "network_port_recipe_result"));

    public static final StreamCodec<RegistryFriendlyByteBuf, Status> STATUS_CODEC = StreamCodec.of(NetworkHatchPayloads::writeStatus, NetworkHatchPayloads::readStatus);
    public static final StreamCodec<RegistryFriendlyByteBuf, Action> ACTION_CODEC = StreamCodec.of(NetworkHatchPayloads::writeAction, NetworkHatchPayloads::readAction);
    public static final StreamCodec<RegistryFriendlyByteBuf, GhostAction> GHOST_ACTION_CODEC = StreamCodec.of(NetworkHatchPayloads::writeGhostAction, NetworkHatchPayloads::readGhostAction);
    public static final StreamCodec<RegistryFriendlyByteBuf, RecipeAction> RECIPE_ACTION_CODEC = StreamCodec.of(NetworkHatchPayloads::writeRecipeAction, NetworkHatchPayloads::readRecipeAction);
    public static final StreamCodec<RegistryFriendlyByteBuf, RecipeResult> RECIPE_RESULT_CODEC = StreamCodec.of((buffer, result) -> {
        buffer.writeUUID(result.session());
        buffer.writeVarInt(result.transferId());
        buffer.writeBoolean(result.applied());
    }, buffer -> new RecipeResult(buffer.readUUID(), buffer.readVarInt(), buffer.readBoolean()));

    private NetworkHatchPayloads() {}

    public enum Operation {
        SELECT_CARRIED,
        SET_AMOUNT,
        CLEAR
    }

    public record Status(
                         int containerId,
                         BlockPos position,
                         UUID session,
                         long sequence,
                         boolean editable,
                         NetworkHatchSnapshot snapshot) {

        public Status {
            position = position.immutable();
            Objects.requireNonNull(session, "session");
            Objects.requireNonNull(snapshot, "snapshot");
            if (containerId < 0 || sequence < 0) {
                throw new IllegalArgumentException("Invalid network port status");
            }
            if (editable && snapshot.resource().ordinal() < 0) {
                throw new IllegalArgumentException("Unsupported physical network port configuration");
            }
        }
    }

    public record Action(
                         int containerId,
                         BlockPos position,
                         UUID session,
                         long revision,
                         Operation operation,
                         int slot,
                         int amount) {

        public Action {
            position = position.immutable();
            Objects.requireNonNull(session, "session");
            Objects.requireNonNull(operation, "operation");
            if (containerId < 0 || revision < 0 || slot < 0 || slot >= 9 || amount < 0 || (operation == Operation.CLEAR) != (amount == 0)) {
                throw new IllegalArgumentException("Invalid network port action");
            }
        }
    }

    /**
     * Quantity-free filter declaration; this packet never grants or moves inventory
     * contents.
     */
    public record GhostAction(
                              int containerId,
                              BlockPos position,
                              UUID session,
                              long revision,
                              int slot,
                              NetworkHatchResource resource) {

        public GhostAction {
            position = position.immutable();
            Objects.requireNonNull(session, "session");
            Objects.requireNonNull(resource, "resource");
            if (containerId < 0 || revision < 0 || slot < 0 || slot >= 9) {
                throw new IllegalArgumentException("Invalid network ghost configuration");
            }
        }
    }

    public record RecipeAction(
                               int containerId,
                               BlockPos position,
                               UUID session,
                               long revision,
                               ResourceLocation recipeId,
                               int transferId,
                               List<Target> previewTargets) {

        public RecipeAction {
            position = position.immutable();
            Objects.requireNonNull(session, "session");
            Objects.requireNonNull(recipeId, "recipeId");
            if (containerId < 0 || revision < 0 || transferId < 0 || previewTargets.isEmpty() || previewTargets.size() > 9) {
                throw new IllegalArgumentException("Invalid network recipe configuration");
            }
            previewTargets = List.copyOf(previewTargets);
        }
    }

    public record RecipeResult(UUID session, int transferId, boolean applied) {}

    private static void writeStatus(RegistryFriendlyByteBuf buffer, Status value) {
        MenuPayloads.write(buffer, value.containerId(), value.position(), value.session());
        buffer.writeVarLong(value.sequence());
        buffer.writeBoolean(value.editable());
        var snapshot = value.snapshot();
        snapshot.resource().write(buffer);
        buffer.writeBoolean(snapshot.input());
        buffer.writeVarLong(snapshot.configRevision());
        buffer.writeBoolean(snapshot.active());
        buffer.writeBoolean(snapshot.supported());
        buffer.writeVarInt(snapshot.rows().size());
        for (var row : snapshot.rows()) {
            writeResource(buffer, row.configured());
            buffer.writeVarInt(row.target());
            writeResource(buffer, row.buffered());
            buffer.writeVarLong(row.stored());
        }
    }

    private static Status readStatus(RegistryFriendlyByteBuf buffer) {
        var header = MenuPayloads.read(buffer);
        int containerId = header.containerId();
        var position = header.position();
        var session = header.identity();
        long sequence = buffer.readVarLong();
        boolean editable = buffer.readBoolean();
        var resource = ResourceType.read(buffer);
        boolean input = buffer.readBoolean();
        long revision = buffer.readVarLong();
        boolean active = buffer.readBoolean();
        boolean supported = buffer.readBoolean();
        int size = buffer.readVarInt();
        if (size != HatchSpec.networkRows(input)) {
            throw new IllegalArgumentException("Invalid network port row count");
        }
        var rows = new ArrayList<NetworkHatchSnapshot.Row>(size);
        for (int index = 0; index < size; index++) {
            rows.add(
                    new NetworkHatchSnapshot.Row(
                            readResource(buffer),
                            buffer.readVarInt(),
                            readResource(buffer),
                            buffer.readVarLong()));
        }

        return new Status(
                containerId,
                position,
                session,
                sequence,
                editable,
                new NetworkHatchSnapshot(resource, input, revision, active, supported, rows));
    }

    private static void writeResource(RegistryFriendlyByteBuf buffer, NetworkHatchResource value) {
        buffer.writeBoolean(value != null);
        if (value != null) {
            NetworkHatchResource.STREAM_CODEC.encode(buffer, value);
        }
    }

    private static NetworkHatchResource readResource(RegistryFriendlyByteBuf buffer) {
        return buffer.readBoolean() ? NetworkHatchResource.STREAM_CODEC.decode(buffer) : null;
    }

    private static void writeAction(RegistryFriendlyByteBuf buffer, Action value) {
        MenuPayloads.write(buffer, value.containerId(), value.position(), value.session());
        buffer.writeVarLong(value.revision());
        buffer.writeEnum(value.operation());
        buffer.writeVarInt(value.slot());
        buffer.writeVarInt(value.amount());
    }

    private static Action readAction(RegistryFriendlyByteBuf buffer) {
        var header = MenuPayloads.read(buffer);
        return new Action(
                header.containerId(),
                header.position(),
                header.identity(),
                buffer.readVarLong(),
                buffer.readEnum(Operation.class),
                buffer.readVarInt(),
                buffer.readVarInt());
    }

    private static void writeGhostAction(RegistryFriendlyByteBuf buffer, GhostAction value) {
        MenuPayloads.write(buffer, value.containerId(), value.position(), value.session());
        buffer.writeVarLong(value.revision());
        buffer.writeVarInt(value.slot());
        NetworkHatchResource.STREAM_CODEC.encode(buffer, value.resource());
    }

    private static GhostAction readGhostAction(RegistryFriendlyByteBuf buffer) {
        var header = MenuPayloads.read(buffer);
        return new GhostAction(
                header.containerId(),
                header.position(),
                header.identity(),
                buffer.readVarLong(),
                buffer.readVarInt(),
                NetworkHatchResource.STREAM_CODEC.decode(buffer));
    }

    private static void writeRecipeAction(RegistryFriendlyByteBuf buffer, RecipeAction value) {
        MenuPayloads.write(buffer, value.containerId(), value.position(), value.session());
        buffer.writeVarLong(value.revision());
        buffer.writeResourceLocation(value.recipeId());
        buffer.writeVarInt(value.transferId());
        buffer.writeVarInt(value.previewTargets().size());
        for (var target : value.previewTargets()) {
            NetworkHatchResource.STREAM_CODEC.encode(buffer, target.resource());
            buffer.writeVarInt(target.amount());
        }
    }

    private static RecipeAction readRecipeAction(RegistryFriendlyByteBuf buffer) {
        var header = MenuPayloads.read(buffer);
        int containerId = header.containerId();
        var position = header.position();
        var session = header.identity();
        long revision = buffer.readVarLong();
        var recipeId = buffer.readResourceLocation();
        int transferId = buffer.readVarInt();
        int size = buffer.readVarInt();
        if (size < 1 || size > 9) {
            throw new IllegalArgumentException("Invalid network recipe target count");
        }
        var previewTargets = new ArrayList<Target>(size);
        for (int index = 0; index < size; index++) {
            previewTargets.add(new Target(NetworkHatchResource.STREAM_CODEC.decode(buffer), buffer.readVarInt()));
        }
        return new RecipeAction(containerId, position, session, revision, recipeId, transferId, previewTargets);
    }
}
