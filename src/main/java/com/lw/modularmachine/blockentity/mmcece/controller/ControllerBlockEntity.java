package com.lw.modularmachine.blockentity.mmcece.controller;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.controller.MachineEvents;
import com.lw.modularmachine.api.controller.VerificationFailure;
import com.lw.modularmachine.api.controller.VerificationState;
import com.lw.modularmachine.block.mmcece.controller.ControllerBlock;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.blockentity.ServerTicking;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.appearance.ControllerAppearance;
import com.lw.modularmachine.machine.appearance.ControllerAppearanceState;
import com.lw.modularmachine.machine.appearance.MachineComponentType;
import com.lw.modularmachine.machine.controller.ControllerBlueprintInventory;
import com.lw.modularmachine.machine.controller.ControllerEnergyTransfer;
import com.lw.modularmachine.machine.controller.GenericControllerDiscovery;
import com.lw.modularmachine.machine.controller.MachineEventPublisher;
import com.lw.modularmachine.machine.controller.lifecycle.ControllerServices;
import com.lw.modularmachine.machine.controller.lifecycle.MachineComponentManager;
import com.lw.modularmachine.machine.controller.ownership.ControllerOwnershipService;
import com.lw.modularmachine.machine.controller.ownership.ControllerOwnershipState;
import com.lw.modularmachine.machine.controller.script.ControllerScriptState;
import com.lw.modularmachine.machine.controller.script.ControllerVisualData;
import com.lw.modularmachine.machine.controller.script.ControllerVisualDataSync;
import com.lw.modularmachine.machine.orientation.ControllerPlacementData;
import com.lw.modularmachine.machine.recipe.command.ControllerCommandState;
import com.lw.modularmachine.machine.recipe.execution.ControllerMetrics;
import com.lw.modularmachine.machine.recipe.execution.PatternProductionService;
import com.lw.modularmachine.machine.recipe.execution.PatternRunSources;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;
import com.lw.modularmachine.machine.upgrade.UpgradeLifecyclePublisher;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Objects;
import java.util.UUID;

/**
 * Internal lifecycle shared by ordinary and factory controllers. Each role
 * assembles its own machine components and owns its production state.
 */
abstract class ControllerBlockEntity extends MMBaseBlockEntity implements MenuProvider, ControllerServices.Host, ServerTicking {

    protected ResourceLocation machineId = ControllerPlacementData.UNBOUND_MACHINE;
    protected StructureService.Registration registration;
    private long conservativeChecks;
    protected VerificationState detachedState = VerificationState.PENDING;
    protected VerificationFailure detachedFailure = VerificationFailure.UNVERIFIED;
    protected final ControllerEnergyTransfer energyTransfer = new ControllerEnergyTransfer(this);
    protected final GenericControllerDiscovery genericDiscovery = new GenericControllerDiscovery();
    protected final ControllerMetrics metrics = new ControllerMetrics();
    protected final ControllerServices services = new ControllerServices(this, this::prepareMachineLoad);
    protected final ControllerBlueprintInventory blueprintInventory = new ControllerBlueprintInventory(
            this::checkBlueprintWrite,
            this::blueprintChanged);
    private ControllerOwnershipState ownership = ControllerOwnershipState.empty();
    private ControllerScriptState controllerScriptState = ControllerScriptState.empty();
    private ControllerVisualData clientVisualData;
    private Tag unsupportedScriptData;
    private ControllerCommandState commandState = new ControllerCommandState();
    private PatternRunSources patternRunSources = new PatternRunSources();

    private final Tint definitionTint = new Tint() {

        @Override
        public int color() {
            var block = getBlockState().getBlock();
            var id = block instanceof ControllerBlock<?> controller && controller.dedicated() != null ? controller.dedicated().machine() : machineId;
            return ControllerAppearance.color(id, level);
        }

        @Override
        public boolean assigned() {
            return false;
        }

        @Override
        public void assign(int rgb) {}
    };

    ControllerBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state, ClientSync.VISUAL, false);
        if (state.getBlock() instanceof ControllerBlock<?> controller && controller.dedicated() != null) {
            machineId = controller.dedicated().machine();
        }
    }

    @Override
    public final boolean acceptsStructureColor() {
        return false;
    }

    @Override
    public final Tint machineTint() {
        return definitionTint;
    }

    protected abstract MachineComponentManager machineComponents();

    protected abstract void prepareMachineLoad();

    protected abstract void clearRuntime();

    protected abstract void blueprintChanged();

    protected abstract boolean startupInProgress();

    protected abstract void invalidateScriptSearch();

    protected abstract void wakeScriptChecks();

    protected abstract boolean prepareTick(ServerLevel server);

    protected abstract void discoverMachine(ServerLevel server);

    protected abstract void advanceProduction(ServerLevel server);

    @Override
    protected final void afterAttach() {
        var components = machineComponents();
        if (!(level instanceof ServerLevel) || components.loaded() || isRemoved()) {
            return;
        }
        components.load();
        refreshAppearanceState();
    }

    @Override
    protected final void beforeDetach(DetachReason reason) {
        detachRuntime();
    }

    @Override
    public final void retireMachine() {
        detachRuntime();
    }

    @Override
    public final void destroyMachine() {
        services.retire(machineComponents(), true);
    }

    private void detachRuntime() {
        clientVisualData = null;
        services.retire(machineComponents(), false);
        clearRuntime();
    }

    @Override
    public final void serverTick() {
        if (!(level instanceof ServerLevel server)) {
            return;
        }
        if (!prepareTick(server) || startupInProgress() || RecipeLifecyclePublisher.isDispatching() || UpgradeLifecyclePublisher.isDispatchingAny()) {
            return;
        }
        var components = machineComponents();
        if (!services.beginTick(components, server)) {
            return;
        }
        try {
            MachineEventPublisher.tick(this, MachineEvents.Type.MACHINE_PRE_TICK);
            if (components.loaded()) {
                discoverMachine(server);
                // Refresh the metadata even when discovery did not change the machine.
                StructureService.register(this);
                services.observeStructure(components, server);
                long now = server.getGameTime();
                // A successful payment replaces the last transfer tick. A retry in the
                // same tick may already have a successful payment.
                boolean wasTransferring = energyTransfer.transferred(now - 1) || energyTransfer.transferred(now);
                advanceProduction(server);
                if (energyTransfer.transferred(now) != wasTransferring) {
                    services.appearanceChanged();
                }
            }
        } finally {
            services.finishTick(server.getGameTime());
            RecipeLifecyclePublisher.machineTick(this);
            MachineEventPublisher.tick(this, MachineEvents.Type.MACHINE_POST_TICK);
            MachineEventPublisher.tick(this, MachineEvents.Type.MACHINE_TICK);
        }
    }

    @Override
    protected final void writeClientData(CompoundTag tag, HolderLookup.Provider registries) {
        tag.merge(ownership.clientTag());
        ControllerVisualData.save(tag, this);
    }

    @Override
    public final ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    protected final void readClientData(CompoundTag tag, HolderLookup.Provider registries) {
        if (level != null) {
            ownership = ControllerOwnershipState.load(tag);
            ControllerVisualData.applyClientTag(this, tag, clientVisualData, machineId, (visual, machine) -> {
                clientVisualData = visual;
                machineId = machine;
            });
        }
    }

    /** Client presentation data, independent from saved server script state. */
    public final String clientCustomData() {
        return clientVisualData == null ? "{}" : clientVisualData.customData();
    }

    @Override
    public final ControllerOwnershipState ownershipState() {
        return ownership;
    }

    @Override
    public final void initializePlayerOwner(UUID playerId) {
        ControllerOwnershipService.requireInitialization(this);
        checkBlueprintWrite();
        var claimed = ownership.claimIfUnowned(playerId);
        if (claimed != ownership) {
            ownership = claimed;
            setChanged();
            ControllerOwnershipService.synchronize(this);
        }
    }

    public final ResourceLocation machineId() {
        return machineId;
    }

    @Override
    public final ResourceLocation blueprintMachineId() {
        return blueprintInventory.machine();
    }

    public final ControllerBlueprintInventory blueprintInventory() {
        return blueprintInventory;
    }

    private void checkBlueprintWrite() {
        if (level instanceof ServerLevel server) {
            ServerThreadGuard.require(server, "Controller blueprint edit");
            if (startupInProgress() || UpgradeLifecyclePublisher.isDispatchingAny() || RecipeLifecyclePublisher.isDispatching()) {
                throw new IllegalStateException("Controller blueprint edit during an active transaction or callback");
            }
        }
    }

    @Override
    public final boolean allowsStructureDefinition(MachineDefinition definition) {
        return !definition.requiresBlueprint() || definition.id().equals(blueprintInventory.machine());
    }

    @Override
    public final BlockPos structurePosition() {
        return worldPosition;
    }

    @Override
    public final Level structureLevel() {
        return level;
    }

    @Override
    public final ResourceLocation structureMachineId() {
        return machineId;
    }

    @Override
    public final boolean structureRemoved() {
        return isRemoved() || services.retired();
    }

    public final StructureService.Registration registration() {
        return registration;
    }

    @Override
    public final StructureService.Registration structureRegistration() {
        return registration;
    }

    @Override
    public final void attach(StructureService.Registration registration) {
        machineComponents().invalidateContext();
        clearStructureCache();
        this.registration = registration;
        detachedState = VerificationState.PENDING;
        detachedFailure = VerificationFailure.UNVERIFIED;
        refreshAppearanceState();
    }

    protected void clearStructureCache() {}

    @Override
    public final void refreshAppearanceState() {
        if (!(level instanceof ServerLevel server) || !matchesStructureBlock(getBlockState())) {
            return;
        }
        ServerThreadGuard.require(server, "Controller appearance refreshed");
        if (structureRemoved() || !server.hasChunkAt(worldPosition) || server.getBlockEntity(worldPosition) != this) {
            return;
        }
        var definition = StructureService.definition(machineId);
        var verification = verificationState();
        boolean formed = verification == VerificationState.CONFIRMED && definition != null;
        boolean hidden = formed && definition.hidesComponent(MachineComponentType.CONTROLLER);
        ControllerAppearance.sync(this, formed, hidden, appearance(server, verification));
    }

    protected abstract ControllerAppearanceState appearance(ServerLevel server, VerificationState verification);

    @Override
    public final void failPreparation(VerificationFailure failure) {
        attach(null);
        detachedState = VerificationState.INVALID;
        detachedFailure = failure;
        refreshAppearanceState();
    }

    public final ControllerMetrics.Snapshot performance() {
        return metrics.snapshot(level);
    }

    @Override
    public final PatternRunSources patternRunSources() {
        return patternRunSources;
    }

    @Override
    public final void patternResourcesChanged() {
        if (machineComponents().loaded() && level instanceof ServerLevel server) {
            if (!server.getServer().isSameThread()) {
                throw new IllegalStateException("Pattern resource notification outside server thread");
            }
            // Wake idle retries; in-flight searches retain their bounded progress and
            // invalidate themselves only when their actual dependencies change.
            wakeRecipeSearch();
            setChanged();
        }
    }

    /**
     * Direct power pauses production without invalidating structure or upgrade
     * bindings.
     */
    public final boolean signalPaused() {
        return level instanceof ServerLevel server && server.getDirectSignalTo(worldPosition) != 0;
    }

    @Override
    public final boolean canCommitProduction() {
        return !UpgradeLifecyclePublisher.isDispatchingAny() && canCommitStructure() && patternRunSources().valid() && !signalPaused();
    }

    public final long conservativeChecks() {
        return conservativeChecks;
    }

    /**
     * Direct section writes need not advance the verifier revision. A conservative
     * production check must therefore read the live structure on each commit.
     * Callers must still recheck their resources after predicate callbacks.
     */
    @Override
    public final boolean revalidateStructure(StructureService.Registration ticket) {
        if (!(level instanceof ServerLevel server)) {
            return false;
        }
        ServerThreadGuard.require(server, "Production check");
        if (ticket == null || registration != ticket || !canCommitProduction()) {
            return false;
        }
        if (!MachineConfig.CONSERVATIVE_COMMIT_CHECK.get()) {
            return true;
        }
        long revision = ticket.verifier.revision();
        var reference = ticket.pattern.modifierReference(server);
        var full = ticket.pattern.fullScan(server, reference);
        conservativeChecks = Math.min(conservativeChecks, Long.MAX_VALUE - full.checks()) + full.checks();
        if (registration != ticket || ticket.verifier.revision() != revision) {
            return false;
        }
        if (full.state() != VerificationState.CONFIRMED) {
            ticket.rejectProof(full.failure(), full.failedIndex(), server.getGameTime());
            return false;
        }

        return ticket.verifyModifierReference(server, reference) && registration == ticket && canCommitProduction();
    }

    protected final boolean productionDeferred(ServerLevel server) {
        return commandExecutionAllowed() && commandState.deferProduction(server.getGameTime());
    }

    @Override
    public final ControllerCommandState commandState() {
        return commandState;
    }

    @Override
    public final boolean commandExecutionAllowed() {
        return commandState.valid() && structureSchemaSupported() && !startupInProgress() && !UpgradeLifecyclePublisher.isDispatchingAny();
    }

    @Override
    public final ControllerScriptState scriptState() {
        if (level instanceof ServerLevel server) {
            ServerThreadGuard.require(server, "Controller script state read");
        }

        return controllerScriptState;
    }

    @Override
    public final boolean scriptStateAvailable() {
        return structureSchemaSupported();
    }

    protected final boolean sharedDataValid() {
        return unsupportedScriptData == null && blueprintInventory.valid();
    }

    @Override
    public boolean scriptStateEditingAllowed() {
        if (!(level instanceof ServerLevel server)) {
            return false;
        }
        ServerThreadGuard.require(server, "Controller script state edited");

        return structureSchemaSupported() && !structureRemoved() && server.hasChunkAt(worldPosition) && server.getBlockEntity(worldPosition) == this && matchesStructureBlock(server.getBlockState(worldPosition)) && !startupInProgress() && !RecipeLifecyclePublisher.isDispatching();
    }

    @Override
    public final boolean replaceControllerScriptState(ControllerScriptState expected, ControllerScriptState replacement) {
        Objects.requireNonNull(expected, "expected");
        Objects.requireNonNull(replacement, "replacement");
        if (!scriptStateEditingAllowed() || controllerScriptState != expected || expected.revision() == Long.MAX_VALUE || replacement.revision() != expected.revision() + 1) {
            return false;
        }
        boolean modifiersChanged = expected.stamp(false) != replacement.stamp(false);
        if (modifiersChanged) {
            PatternProductionService.invalidate(this);
        }
        services.appearanceChanged();
        controllerScriptState = replacement;
        if (!expected.snapshot().customData().equals(replacement.snapshot().customData())) {
            ControllerVisualDataSync.schedule(this);
        }
        if (modifiersChanged) {
            invalidateScriptSearch();
        } else {
            // Only checks that can see controller data invalidate their ticket. Idle
            // rejections still need a wake when a script changes its decision.
            wakeScriptChecks();
        }
        setChanged();

        return true;
    }

    @Override
    public final boolean clearControllerScriptState() {
        if (!scriptStateEditingAllowed()) {
            return false;
        }
        var previous = controllerScriptState;
        if (previous.isEmpty()) {
            return true;
        }

        return replaceControllerScriptState(previous, previous.cleared());
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        saveControllerData(tag, registries, false);
    }

    protected final void saveControllerData(CompoundTag tag, HolderLookup.Provider registries, boolean portable) {
        ownership.save(tag);
        tag.put(ControllerCommandState.NBT_KEY, commandState.save(portable));
        tag.put(PatternRunSources.NBT_KEY, patternRunSources.save());
        tag.put("controller_blueprint", blueprintInventory.save(registries));
        tag.put(
                ControllerScriptState.NBT_KEY,
                unsupportedScriptData == null ? controllerScriptState.save() : unsupportedScriptData.copy());
    }

    // Both roles check their transaction guards before reaching this point.
    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        machineComponents().invalidateContext();
        super.loadAdditional(tag, registries);
        ownership = ControllerOwnershipState.load(tag);
        commandState = ControllerCommandState.load(tag.get(ControllerCommandState.NBT_KEY));
        patternRunSources = PatternRunSources.load(tag.get(PatternRunSources.NBT_KEY));
        controllerScriptState = ControllerScriptState.empty();
        unsupportedScriptData = null;
        try {
            controllerScriptState = ControllerScriptState.load(tag.get(ControllerScriptState.NBT_KEY));
        } catch (RuntimeException invalidScriptData) {
            unsupportedScriptData = tag.get(ControllerScriptState.NBT_KEY).copy();
            ModularMachine.LOGGER.warn(
                    "Ignoring invalid controller script data at {} and preserving the original tag ({})",
                    getBlockPos(),
                    invalidScriptData.getMessage());
        }
        genericDiscovery.clear();
        blueprintInventory.load(registries, tag.get("controller_blueprint"));
        restoreProduction(tag, registries);
        machineComponents().restored();
    }

    protected abstract void restoreProduction(CompoundTag tag, HolderLookup.Provider registries);
}
