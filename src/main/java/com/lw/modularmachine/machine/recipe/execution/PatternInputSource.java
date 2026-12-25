package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.blockentity.ae2.PatternMirrorBlockEntity;
import com.lw.modularmachine.blockentity.ae2.PatternProviderBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.network.pattern.PatternContainerRef;
import com.lw.modularmachine.machine.network.pattern.PatternJobs;
import com.lw.modularmachine.machine.network.pattern.PatternProviderState;
import com.lw.modularmachine.machine.network.pattern.PatternRecipeDefinition;
import com.lw.modularmachine.machine.network.pattern.PatternResourceKey;
import com.lw.modularmachine.machine.network.pattern.PatternResourceLedger;
import com.lw.modularmachine.machine.recipe.ingredient.ItemStackSnapshots;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.fluids.FluidStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Internal frozen resource scope. Gateways never own a second inventory. */
public final class PatternInputSource {

    private final PatternProviderBlockEntity provider;
    private final BlockEntity gateway;
    private final ServerLevel level;
    private final BlockPos providerPosition;
    private final BlockPos gatewayPosition;
    private final long bindingRevision;
    private final long resourceRevision;
    private final long stateRevision;
    private final UUID instance;
    private final UUID providerId;
    private final String selector;
    private final PatternContainerRef container;
    private final UUID job;
    private final UUID run;
    private final PatternRecipeDefinition definition;
    private final Map<PatternResourceKey, Long> resources;
    private final int startLimit;
    private final PatternProviderState.Share share;
    private final PatternJobs searchJobs;
    private final Independent independent;
    private final Identity identity;

    /**
     * Detached identity for one controller's matcher cache. No physical inventory
     * or CPU link.
     */
    public record Identity(
                           ResourceLocation dimension,
                           BlockPos providerPosition,
                           UUID providerId,
                           UUID instance,
                           BlockPos gatewayPosition,
                           UUID gatewayInstance,
                           long bindingRevision,
                           String selector,
                           PatternContainerRef container,
                           UUID job,
                           PatternRecipeDefinition definition) {}

    static final class Independent {

        private final List<ItemStack> items;
        private final FluidStack fluid;
        private final long stateRevision;
        private final long itemRevision;
        private final long fluidRevision;

        Independent(PatternProviderBlockEntity provider) {
            stateRevision = provider.state().revision();
            itemRevision = provider.independentItemRevision();
            fluidRevision = provider.independentFluidRevision();
            var copy = new ArrayList<ItemStack>();
            for (int slot = 0; slot < provider.independentItems().getSlots(); slot++) {
                copy.add(
                        ItemStackSnapshots
                                .detached(provider.independentItems().getStackInSlot(slot), provider.getLevel().registryAccess()));
            }
            items = List.copyOf(copy);
            fluid = provider.independentFluid().getFluid().copy();
        }

        boolean current(PatternProviderBlockEntity provider) {
            return current(provider, true);
        }

        boolean current(PatternProviderBlockEntity provider, boolean checkFluid) {
            if (itemRevision != provider.independentItemRevision()) {
                for (int slot = 0; slot < items.size(); slot++) {
                    if (!ItemStack.matches(items.get(slot), provider.independentItems().getStackInSlot(slot))) {
                        return false;
                    }
                }
            }
            if (!checkFluid || fluidRevision == provider.independentFluidRevision()) {
                return true;
            }
            var live = provider.independentFluid().getFluid();
            return fluid.getAmount() == live.getAmount() && FluidStack.isSameFluidSameComponents(fluid, live);
        }
    }

    PatternInputSource(PatternProviderBlockEntity provider, BlockEntity gateway, String selector, PatternContainerRef container, UUID job, UUID run) {
        this(provider, gateway, selector,
                container == null ? null : Objects.requireNonNull(provider.state().share(container, job)), run, null,
                new Independent(provider), -1, null);
    }

    PatternInputSource(PatternProviderBlockEntity provider, BlockEntity gateway, String selector, PatternContainerRef container, UUID job, UUID run, PatternProviderState.ContainerView view, PatternRecipeDefinition decoded) {
        this(provider, gateway, selector, container == null ? null : fromView(container, job, view), run, decoded,
                new Independent(provider), -1, null);
    }

    private static PatternProviderState.Share fromView(PatternContainerRef container, UUID job, PatternProviderState.ContainerView view) {
        if (view == null || !view.address().equals(container)) {
            throw new IllegalArgumentException("Mismatched pattern source snapshot");
        }
        var ledger = view.resources();
        var receipt = job == null ? null : Objects.requireNonNull(ledger.receipts().get(job));
        var metadata = new PatternProviderState.ContainerMetadata(
                container,
                view.pattern(),
                view.resourceRevision(),
                view.retired());
        var context = new PatternResourceLedger.SourceContext(
                ledger.returnRequested(),
                receipt == null ? null : receipt.status(),
                receipt == null ? ledger.unownedRuns() : receipt.runs());
        return new PatternProviderState.Share(
                metadata,
                job,
                context,
                receipt == null ? ledger.unowned() : receipt.remaining());
    }

    PatternInputSource(PatternProviderBlockEntity provider, BlockEntity gateway, String selector, PatternProviderState.Share share, UUID run, PatternRecipeDefinition decoded, Independent independent, int checkedLimit, PatternJobs searchJobs) {
        this.provider = provider;
        this.gateway = gateway;
        this.independent = independent;
        this.share = share;
        this.searchJobs = searchJobs;
        level = (ServerLevel) provider.getLevel();
        providerPosition = provider.getBlockPos().immutable();
        gatewayPosition = gateway == null ? null : gateway.getBlockPos().immutable();
        this.selector = selector;
        container = share == null ? null : share.metadata().address();
        job = share == null ? null : share.job();
        this.run = run;
        bindingRevision = gateway instanceof PatternMirrorBlockEntity mirror ? mirror.bindingRevision() : 0;
        resourceRevision = provider.resourceRevision();
        // A later job may be visited several ticks after the provider's ledger
        // snapshot. Never give a share from that snapshot a newer version stamp.
        stateRevision = independent.stateRevision;
        instance = provider.instanceId();
        providerId = provider.providerId();
        if (share == null) {
            definition = null;
            resources = Map.of();
            startLimit = Integer.MAX_VALUE;
        } else {
            definition = decoded != null ? decoded : provider.connection()
                    .pattern(share.metadata().pattern().stack(level.registryAccess())).orElse(null);
            if (run != null && !share.context().runs().contains(run)) {
                throw new IllegalStateException("Pattern paid run has no matching receipt");
            }
            resources = run != null || share.canSearch() ? share.remaining() : Map.of();
            startLimit = run == null && definition != null && share.canSearch() ? (checkedLimit < 0 ? startLimit(share, definition) : checkedLimit) : 0;
        }
        var gatewayId = gateway instanceof PatternMirrorBlockEntity mirror ? mirror.instanceId() : instance;
        identity = new Identity(
                level.dimension().location(),
                providerPosition,
                providerId,
                instance,
                gatewayPosition,
                gatewayId,
                bindingRevision,
                selector,
                container,
                job,
                definition);
    }

    private static int startLimit(PatternProviderState.Share share, PatternRecipeDefinition definition) {
        int limit = Integer.MAX_VALUE;
        for (var input : definition.inputs().entrySet()) {
            limit = limitFor(share, input, limit);
        }
        return limit;
    }

    static int limitFor(PatternProviderState.Share share, Map.Entry<PatternResourceKey, Long> input, int limit) {
        return (int) Math.min(limit, share.remaining().getOrDefault(input.getKey(), 0L) / input.getValue());
    }

    public Identity identity() {
        return identity;
    }

    long hatchRevision(HatchKind kind, boolean separate) {
        if (separate) {
            return kind == HatchKind.ITEM_INPUT ? independent.itemRevision : independent.fluidRevision;
        }
        return share == null ? 0 : share.metadata().resourceRevision();
    }

    public PatternProviderBlockEntity provider() {
        return provider;
    }

    RecipeHatchSnapshot independentItemHatch() {
        var amounts = independent.items.stream().map(stack -> (long) stack.getCount()).toList();
        return new RecipeHatchSnapshot(
                this,
                HatchKind.ITEM_INPUT,
                0,
                true,
                independent.items,
                amounts,
                List.of(),
                FluidStack.EMPTY,
                ChemicalStackData.EMPTY);
    }

    FluidStack capturedIndependentFluid() {
        return independent.fluid.copy();
    }

    public String selector() {
        return selector;
    }

    public PatternContainerRef container() {
        return container;
    }

    public UUID job() {
        return job;
    }

    public UUID run() {
        return run;
    }

    public UUID instance() {
        return instance;
    }

    public UUID providerId() {
        return providerId;
    }

    public long stateRevision() {
        return stateRevision;
    }

    public long revision() {
        return resourceRevision;
    }

    public PatternRecipeDefinition definition() {
        return definition;
    }

    public Map<PatternResourceKey, Long> resources() {
        return resources;
    }

    public int startLimit() {
        return startLimit;
    }

    public boolean sameScope(PatternInputSource other) {
        return other != null && provider == other.provider && Objects.equals(container, other.container) && Objects.equals(job, other.job) && selector.equals(other.selector);
    }

    /**
     * Selected payment addresses may rebind only within the same gateway generation
     * and receipt scope.
     */
    boolean samePaymentScope(PatternInputSource other) {
        return sameScope(other) && level == other.level && providerPosition.equals(other.providerPosition) && gateway == other.gateway && Objects.equals(gatewayPosition, other.gatewayPosition) && bindingRevision == other.bindingRevision && instance.equals(other.instance) && providerId.equals(other.providerId) && Objects.equals(run, other.run) && Objects.equals(definition, other.definition);
    }

    /**
     * Stable source/order identity for detached work. Resource/share amounts,
     * independent stack keys and capacities are intentionally not compared.
     */
    public boolean contextCurrent() {
        ServerThreadGuard.require(level, "Pattern source context");
        // Search sources already paid for CPU discovery and verify all competing
        // jobs under the owner budget. Detached inspection has no such proof.
        if (run != null || job == null || searchJobs != null) {
            return contextStampCurrent();
        }
        // The external job authority may reenter. Finish with the callback-free
        // provider, slot generation and receipt fences rather than trusting the
        // snapshot checked before that call.
        return contextStampCurrent() && PatternJobs.canStart(level, job) && contextStampCurrent();
    }

    /** Callback-free local source fences after external job/owner predicates. */
    boolean contextStampCurrent() {
        ServerThreadGuard.require(level, "Pattern source context");
        return contextIdentityCurrent() && contextScopeCurrent() && contextGatewayCurrent() && (job == null || searchJobs == null || searchJobs.observedAvailable(job));
    }

    private boolean contextIdentityCurrent() {
        return !provider.isRemoved() && provider.getLevel() == level && provider.getBlockPos().equals(providerPosition) && level.hasChunkAt(providerPosition) && level.getBlockEntity(providerPosition) == provider && provider.schemaSupported() && provider.canMutate() && provider.instanceId().equals(instance) && provider.providerId().equals(providerId) && provider.independentItems().getSlots() == independent.items.size();
    }

    private boolean contextScopeCurrent() {
        if (container == null) {
            return true;
        }
        var context = provider.state().sourceContext(container, job).orElse(null);
        if (context == null || share == null || context.retired() != share.metadata().retired() || !context.pattern().equals(share.metadata().pattern())) {
            return false;
        }
        var resources = context.resources();
        if (run != null) {
            // Cancellation and manual return preserve an already-paid run's scope.
            return resources.runs().contains(run);
        }
        var metadata = provider.state().currentMetadata(container.slot()).orElse(null);
        if (metadata == null || !metadata.address().equals(container)) {
            return false;
        }
        return resources.equals(share.context());
    }

    private boolean contextGatewayCurrent() {
        // Paid runs keep their provider/receipt after a mirror is unbound, matching
        // the original strict current() contract.
        if (run != null) {
            return true;
        }
        if (gateway == null || gateway.isRemoved() || gateway.getLevel() != level || !gateway.getBlockPos().equals(gatewayPosition) || !level.hasChunkAt(gatewayPosition) || level.getBlockEntity(gatewayPosition) != gateway) {
            return false;
        }
        return !(gateway instanceof PatternMirrorBlockEntity mirror) || mirror.bindingRevision() == bindingRevision && mirror.resolveProvider().orElse(null) == provider;
    }

    /** Recapture stock within this exact source scope; it remains read-only. */
    Optional<PatternInputSource> refreshContext() {
        if (!contextCurrent()) {
            return Optional.empty();
        }
        var view = container == null ? null : provider.state().share(container, job);
        if (container != null && view == null) {
            return Optional.empty();
        }
        var fresh = new PatternInputSource(
                provider,
                gateway,
                selector,
                view,
                run,
                definition,
                new Independent(provider),
                -1,
                searchJobs);
        return contextCurrent() && samePaymentScope(fresh) && fresh.current() ? Optional.of(fresh) : Optional.empty();
    }

    public boolean current() {
        if (!contextCurrent()) {
            return false;
        }
        long currentResources = provider.resourceRevision();
        long currentState = provider.state().revision();
        if (share != null && (currentState != stateRevision || run == null && provider.state().currentMetadata(container.slot())
                .map(value -> value.resourceRevision() != share.metadata().resourceRevision()).orElse(true))) {
            var live = provider.state().share(container, job);
            if (live == null || !live.remaining().equals(share.remaining())) {
                return false;
            }
        }
        if (!independent.current(provider)) {
            return false;
        }
        // Compare local stamps again after both external CPU authority and component
        // predicates.
        return contextStampCurrent() && provider.resourceRevision() == currentResources && provider.state().revision() == currentState;
    }
}
