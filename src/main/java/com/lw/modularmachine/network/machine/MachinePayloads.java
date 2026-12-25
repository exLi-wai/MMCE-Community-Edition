package com.lw.modularmachine.network.machine;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.controller.MachineControllerApi;
import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.upgrade.UpgradeRatio.Display;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfiguration.ConfigurationResult;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.parallel.ParallelCapacity;
import com.lw.modularmachine.machine.recipe.execution.ControllerMetrics;
import com.lw.modularmachine.network.SnapshotPages;
import com.lw.modularmachine.network.gui.MenuModulePayloads;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static com.lw.modularmachine.network.machine.MachinePayloadText.requireText;

/** Versioned, bounded controller state payloads for menus and observers. */
public final class MachinePayloads {

    public static final int PROTOCOL_VERSION = 6;
    public static final int FACTORY_STATUS_VERSION = 9;
    public static final int RESOURCE_PROTOCOL_VERSION = 4;
    public static final int MAX_SHORTAGES = 8;
    public static final int MAX_TEXT_LENGTH = 512;
    public static final ResourceLocation STATUS_ID = ResourceLocation
            .fromNamespaceAndPath(ModularMachine.MODID, "controller_status");
    public static final CustomPacketPayload.Type<ControllerStatusPayload> STATUS_TYPE = new CustomPacketPayload.Type<>(
            STATUS_ID);
    public static final StreamCodec<RegistryFriendlyByteBuf, ControllerStatusPayload> STATUS_CODEC = StreamCodec
            .of(ControllerPayloadCodec::writeStatus, ControllerPayloadCodec::readStatus);
    public static final ResourceLocation RESOURCE_STATUS_ID = ResourceLocation
            .fromNamespaceAndPath(ModularMachine.MODID, "resource_port_status");
    public static final CustomPacketPayload.Type<ResourceHatchStatusPayload> RESOURCE_STATUS_TYPE = new CustomPacketPayload.Type<>(
            RESOURCE_STATUS_ID);
    public static final StreamCodec<RegistryFriendlyByteBuf, ResourceHatchStatusPayload> RESOURCE_STATUS_CODEC = StreamCodec
            .of(ResourceHatchPayloadCodec::writeResourceStatus, ResourceHatchPayloadCodec::readResourceStatus);
    public static final ResourceLocation RESOURCE_ACTION_ID = ResourceLocation
            .fromNamespaceAndPath(ModularMachine.MODID, "resource_port_action");
    public static final CustomPacketPayload.Type<ResourceHatchActionPayload> RESOURCE_ACTION_TYPE = new CustomPacketPayload.Type<>(
            RESOURCE_ACTION_ID);
    public static final StreamCodec<RegistryFriendlyByteBuf, ResourceHatchActionPayload> RESOURCE_ACTION_CODEC = StreamCodec
            .of(ResourceHatchPayloadCodec::writeResourceAction, ResourceHatchPayloadCodec::readResourceAction);
    public static final ResourceLocation FACTORY_STATUS_ID = ResourceLocation
            .fromNamespaceAndPath(ModularMachine.MODID, "factory_status");
    public static final CustomPacketPayload.Type<FactoryStatusPage> FACTORY_STATUS_TYPE = new CustomPacketPayload.Type<>(
            FACTORY_STATUS_ID);
    public static final StreamCodec<RegistryFriendlyByteBuf, FactoryStatusPayload> FACTORY_STATUS_CODEC = StreamCodec
            .of(FactoryPayloadCodec::writeFactoryStatus, FactoryPayloadCodec::readFactoryStatus);
    public static final ResourceLocation FACTORY_ACTION_ID = ResourceLocation
            .fromNamespaceAndPath(ModularMachine.MODID, "factory_action");
    public static final CustomPacketPayload.Type<FactoryThreadActionPayload> FACTORY_ACTION_TYPE = new CustomPacketPayload.Type<>(
            FACTORY_ACTION_ID);
    public static final StreamCodec<RegistryFriendlyByteBuf, FactoryThreadActionPayload> FACTORY_ACTION_CODEC = StreamCodec
            .of(FactoryPayloadCodec::writeFactoryAction, FactoryPayloadCodec::readFactoryAction);
    public static final CustomPacketPayload.Type<FactoryThreadResultPayload> FACTORY_RESULT_TYPE = new CustomPacketPayload.Type<>(
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "factory_action_result"));
    public static final StreamCodec<RegistryFriendlyByteBuf, FactoryThreadResultPayload> FACTORY_RESULT_CODEC = StreamCodec
            .of(FactoryPayloadCodec::writeFactoryResult, FactoryPayloadCodec::readFactoryResult);
    static final StreamCodec<RegistryFriendlyByteBuf, FactoryStatusPage> FACTORY_PAGE_CODEC = StreamCodec
            .of((buffer, page) -> {
                buffer.writeVarInt(page.containerId());
                buffer.writeUUID(page.session());
                buffer.writeBlockPos(page.position());
                SnapshotPages.write(buffer, page.part());
            },
                    buffer -> new FactoryStatusPage(
                            buffer.readVarInt(),
                            buffer.readUUID(),
                            buffer.readBlockPos(),
                            SnapshotPages.read(buffer, FactoryStatusSync.PAGE_BYTES)));
    private static volatile Consumer<ControllerStatusPayload> clientReceiver = ignored -> {};
    private static volatile Consumer<ResourceHatchStatusPayload> resourceClientReceiver = ignored -> {};
    private static volatile Consumer<FactoryStatusPage> factoryClientReceiver = ignored -> {};

    private static volatile Consumer<FactoryThreadResultPayload> factoryResultReceiver = ignored -> {};

    private MachinePayloads() {}

    public static void register(RegisterPayloadHandlersEvent event) {
        MenuModulePayloads.register(event);
        event.registrar("1").playToServer(CreativeFactoryDestroy.TYPE, CreativeFactoryDestroy.CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player) {
                payload.handle(player);
            }
        });
        event.registrar(String.valueOf(PROTOCOL_VERSION)).playToClient(STATUS_TYPE, STATUS_CODEC, (payload, context) -> {
            context.enqueueWork(() -> clientReceiver.accept(payload));
        });
        event.registrar(String.valueOf(RESOURCE_PROTOCOL_VERSION)).playToClient(
                RESOURCE_STATUS_TYPE,
                RESOURCE_STATUS_CODEC,
                (payload, context) -> context.enqueueWork(() -> resourceClientReceiver.accept(payload)));
        event.registrar(String.valueOf(RESOURCE_PROTOCOL_VERSION)).playToServer(
                RESOURCE_ACTION_TYPE,
                RESOURCE_ACTION_CODEC,
                (payload, context) -> context.enqueueWork(() -> MachinePayloadActions.handleResourceAction(payload, context)));
        event.registrar(String.valueOf(FACTORY_STATUS_VERSION)).playToClient(
                FACTORY_STATUS_TYPE,
                FACTORY_PAGE_CODEC,
                (payload, context) -> context.enqueueWork(() -> factoryClientReceiver.accept(payload)));
        event.registrar(String.valueOf(FACTORY_STATUS_VERSION)).playToClient(
                FACTORY_RESULT_TYPE,
                FACTORY_RESULT_CODEC,
                (payload, context) -> context.enqueueWork(() -> factoryResultReceiver.accept(payload)));
        event.registrar(String.valueOf(FACTORY_STATUS_VERSION)).playToServer(
                FACTORY_ACTION_TYPE,
                FACTORY_ACTION_CODEC,
                (payload, context) -> context.enqueueWork(() -> MachinePayloadActions.handleFactoryAction(payload, context)));
    }

    public static void setClientReceiver(Consumer<ControllerStatusPayload> receiver) {
        clientReceiver = receiver == null ? ignored -> {} : receiver;
    }

    public static void setResourceClientReceiver(Consumer<ResourceHatchStatusPayload> receiver) {
        resourceClientReceiver = receiver == null ? ignored -> {} : receiver;
    }

    public static void setFactoryClientReceiver(Consumer<FactoryStatusPage> receiver) {
        factoryClientReceiver = receiver == null ? ignored -> {} : receiver;
    }

    public static void setFactoryResultReceiver(Consumer<FactoryThreadResultPayload> receiver) {
        factoryResultReceiver = receiver == null ? ignored -> {} : receiver;
    }

    public static boolean interact(ServerPlayer player, ResourceHatchComponent target) {
        var hand = player.getMainHandItem().isEmpty() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        return !player.getItemInHand(hand).isEmpty() && MachinePayloadActions.interact(player, hand, target);
    }

    public static ResourceHatchStatusPayload resourceStatus(MachineHatchBlockEntity hatch) {
        return MachineStatusSnapshots.resourceStatus(hatch);
    }

    public record ResourceHatchStatusPayload(
                                             int version,
                                             BlockPos position,
                                             HatchKind kind,
                                             String tier,
                                             long amount,
                                             long capacity,
                                             long transferLimit,
                                             FluidStack fluid,
                                             ChemicalStackData chemical)
            implements CustomPacketPayload {

        public ResourceHatchStatusPayload {
            if (version != RESOURCE_PROTOCOL_VERSION || position == null || kind == null || kind.resource() == ResourceType.ITEM || tier == null || !tier.matches("[a-z_]{1,32}") || amount < 0 || capacity <= 0 || amount > capacity && kind.resource() != ResourceType.CHEMICAL && kind.resource() != ResourceType.FLUID || transferLimit < 0 || fluid == null || chemical == null || kind.resource() != ResourceType.FLUID && !fluid.isEmpty() || kind.resource() == ResourceType.FLUID && fluid.getAmount() != amount || kind.resource() != ResourceType.CHEMICAL && !chemical.isEmpty() || kind.resource() == ResourceType.CHEMICAL && chemical.amount() != amount) {
                throw new IllegalArgumentException("Invalid resource port status payload");
            }
            position = position.immutable();
            fluid = fluid.copy();
        }

        @Override
        public FluidStack fluid() {
            return fluid.copy();
        }

        @Override
        public CustomPacketPayload.Type<ResourceHatchStatusPayload> type() {
            return RESOURCE_STATUS_TYPE;
        }
    }

    public record ResourceHatchActionPayload(int version, BlockPos position, InteractionHand hand)
            implements
            CustomPacketPayload {

        public ResourceHatchActionPayload {
            if (version != RESOURCE_PROTOCOL_VERSION || position == null || hand == null) {
                throw new IllegalArgumentException("Invalid resource port action payload");
            }
            position = position.immutable();
        }

        @Override
        public CustomPacketPayload.Type<ResourceHatchActionPayload> type() {
            return RESOURCE_ACTION_TYPE;
        }
    }

    public record FactoryStatusPayload(
                                       int version,
                                       BlockPos position,
                                       ResourceLocation machineId,
                                       long generation,
                                       int schedulerCursor,
                                       boolean persistentStateValid,
                                       boolean signalPaused,
                                       String structureState,
                                       String structureFailure,
                                       int averageTickMicros,
                                       int averageSearchMicros,
                                       ParallelCapacity.Allowance allowance,
                                       int initialSize,
                                       List<FactoryStatusThread> threads) {

        public FactoryStatusPayload {
            if (version != FACTORY_STATUS_VERSION || generation < 1 || allowance == null || machineId == null || schedulerCursor < 0 || structureState == null || structureFailure == null || averageTickMicros < 0 || averageSearchMicros < 0 || initialSize < -1 || threads == null || initialSize >= 0 && threads.size() > initialSize) {
                throw new IllegalArgumentException("Invalid factory status payload");
            }
            position = position.immutable();
            requireText(structureState);
            requireText(structureFailure);
            threads = List.copyOf(threads);
        }
    }

    public record FactoryStatusPage(int containerId, UUID session, BlockPos position, SnapshotPages.Part part)
            implements
            CustomPacketPayload {

        public FactoryStatusPage {
            if (containerId < 0 || session == null || position == null || part == null) {
                throw new IllegalArgumentException("Invalid factory menu");
            }
            position = position.immutable();
        }

        @Override
        public CustomPacketPayload.Type<FactoryStatusPage> type() {
            return FACTORY_STATUS_TYPE;
        }
    }

    /** Correlates an edit with one open menu and the exact row the player saw. */
    public record FactoryActionRequest(
                                       int containerId,
                                       UUID session,
                                       long generation,
                                       BlockPos position,
                                       ResourceLocation machineId,
                                       String threadId,
                                       long sequence,
                                       long expectedRevision,
                                       FactoryAction action) {

        public FactoryActionRequest {
            if (containerId < 0 || session == null || generation < 1 || position == null || machineId == null || !RecipeExecutionOptions.validThreadName(threadId) || sequence < 1 || expectedRevision < 0 || action == null) {
                throw new IllegalArgumentException("Invalid factory action request");
            }
            position = position.immutable();
        }
    }

    public record FactoryThreadActionPayload(
                                             int version,
                                             FactoryActionRequest request,
                                             ResourceLocation lockedRecipe,
                                             boolean enabled,
                                             int parallelLimit,
                                             long upgradeRevision)
            implements CustomPacketPayload {

        public FactoryThreadActionPayload {
            if (version != FACTORY_STATUS_VERSION || request == null || parallelLimit < 1 || upgradeRevision < 0 || lockedRecipe != null && (request.action() != FactoryAction.SET_LOCKED_RECIPE || !RecipeExecutionOptions.validRecipeId(lockedRecipe))) {
                throw new IllegalArgumentException("Invalid factory thread action payload");
            }
        }

        @Override
        public CustomPacketPayload.Type<FactoryThreadActionPayload> type() {
            return FACTORY_ACTION_TYPE;
        }
    }

    /**
     * Through sequence covers pages already captured, including any still being
     * transmitted.
     */
    public record FactoryThreadResultPayload(
                                             int version,
                                             FactoryActionRequest request,
                                             ConfigurationResult result,
                                             long throughSequence,
                                             FactoryStatusThread thread)
            implements CustomPacketPayload {

        public FactoryThreadResultPayload {
            if (version != FACTORY_STATUS_VERSION || request == null || result == null || throughSequence < 1 || thread == null && result != ConfigurationResult.THREAD_NOT_FOUND && result != ConfigurationResult.STALE || thread != null && (!thread.machineId().equals(request.machineId()) || !thread.threadId().equals(request.threadId())) || result == ConfigurationResult.SUCCESS && thread.revision() <= request.expectedRevision() || result == ConfigurationResult.NO_CHANGE && thread.revision() != request.expectedRevision()) {
                throw new IllegalArgumentException("Invalid factory action result");
            }
        }

        @Override
        public CustomPacketPayload.Type<FactoryThreadResultPayload> type() {
            return FACTORY_RESULT_TYPE;
        }
    }

    public enum FactoryAction {
        SET_LOCKED_RECIPE,
        SET_ENABLED,
        SET_PARALLEL_LIMIT
    }

    public record FactoryStatusThread(
                                      String threadId,
                                      ResourceLocation machineId,
                                      ResourceLocation lockedRecipe,
                                      boolean enabled,
                                      int priority,
                                      int parallelIntent,
                                      int parallelLimit,
                                      boolean upgradeActive,
                                      long upgradeRevision,
                                      Display speed,
                                      Display energy,
                                      Display fluid,
                                      String state,
                                      String reason,
                                      long revision,
                                      UUID runId,
                                      String runState,
                                      int progress,
                                      int duration) {

        public FactoryStatusThread {
            if (threadId == null || !RecipeExecutionOptions.validThreadName(threadId) || machineId == null || lockedRecipe != null && !RecipeExecutionOptions.validRecipeId(lockedRecipe) || priority < FactoryThreadState.MIN_PRIORITY || priority > FactoryThreadState.MAX_PRIORITY || parallelIntent < 1 || !upgradeActive && parallelLimit != 1 || parallelLimit < 1 || speed == null || energy == null || fluid == null || upgradeRevision < 0 || state == null || reason == null || revision < 0 || runState == null || progress < 0 || duration < 0 || progress > duration || runId == null) {
                throw new IllegalArgumentException("Invalid factory status thread");
            }
        }
    }

    public record ControllerStatusPayload(
                                          int version,
                                          BlockPos position,
                                          ResourceLocation machineId,
                                          long definitionEpoch,
                                          String structureState,
                                          String structureFailure,
                                          String front,
                                          int roll,
                                          boolean productionAllowed,
                                          long successfulTransfers,
                                          long bindingRebuilds,
                                          String recipeStatus,
                                          String recipeId,
                                          String runState,
                                          int progress,
                                          int duration,
                                          int averageTickMicros,
                                          int averageSearchMicros,
                                          List<Shortage> shortages)
            implements CustomPacketPayload {

        public ControllerStatusPayload {
            if (version != PROTOCOL_VERSION || definitionEpoch < 0 || roll < 0 || roll > 3 || progress < 0 || duration < 0 || progress > duration || averageTickMicros < 0 || averageSearchMicros < 0 || shortages.size() > MAX_SHORTAGES) {
                throw new IllegalArgumentException("Invalid controller status payload");
            }
            position = position.immutable();
            shortages = List.copyOf(shortages);
            requireText(structureState);
            requireText(structureFailure);
            requireText(front);
            requireText(recipeStatus);
            requireText(recipeId);
            requireText(runState);
        }

        public static ControllerStatusPayload from(MachineControllerApi.Snapshot snapshot, ControllerMetrics.Snapshot performance) {
            var run = snapshot.runningRun().orElse(null);
            var shortages = new ArrayList<Shortage>();
            snapshot.recipeInputDiagnostic().ifPresent(
                    diagnostic -> diagnostic.shortages().forEach(
                            shortage -> shortages
                                    .add(new Shortage(shortage.key(), shortage.required(), shortage.available(), shortage.missing()))));
            return new ControllerStatusPayload(
                    PROTOCOL_VERSION,
                    snapshot.position(),
                    snapshot.machineId(),
                    snapshot.definitionEpoch(),
                    snapshot.structureState().name(),
                    snapshot.structureFailure().name(),
                    snapshot.orientation().front().getSerializedName(),
                    snapshot.orientation().roll(),
                    snapshot.productionAllowed(),
                    snapshot.successfulTransfers(),
                    snapshot.bindingRebuilds(),
                    snapshot.recipeRunStatus().name(),
                    run == null ? "" : run.recipeId().toString(),
                    run == null ? "" : run.state().name(),
                    run == null ? 0 : run.progress(),
                    run == null ? 0 : run.duration(),
                    performance.tickMicros(),
                    performance.searchMicros(),
                    shortages);
        }

        @Override
        public CustomPacketPayload.Type<ControllerStatusPayload> type() {
            return STATUS_TYPE;
        }
    }

    public record Shortage(String key, long required, long available, long missing) {

        public Shortage {
            requireText(key);
            if (required <= 0 || available < 0 || missing <= 0 || missing != required - Math.min(required, available)) {
                throw new IllegalArgumentException("Invalid shortage");
            }
        }
    }
}
