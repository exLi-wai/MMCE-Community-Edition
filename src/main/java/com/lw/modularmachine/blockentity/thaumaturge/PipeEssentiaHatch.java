package com.lw.modularmachine.blockentity.thaumaturge;

import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceParticipant;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.blockentity.ServerTicking;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.appearance.MachineColorState;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource.ReplenishmentProof;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;

import com.leclowndu93150.thaumaturge.api.aspect.AspectList;
import com.leclowndu93150.thaumaturge.api.aspect.IAspect;
import com.leclowndu93150.thaumaturge.api.aspect.IAspectSource;
import com.leclowndu93150.thaumaturge.api.aspect.TTAspects;
import com.leclowndu93150.thaumaturge.api.aura.AuraHelper;
import com.leclowndu93150.thaumaturge.api.essentia.EssentiaCapabilities;
import com.leclowndu93150.thaumaturge.api.essentia.EssentiaPull;
import com.leclowndu93150.thaumaturge.api.essentia.IEssentiaConduit;

public final class PipeEssentiaHatch extends MMBaseBlockEntity implements MachineColorable, ServerTicking, EssentiaComponent.Host, IEssentiaConduit, IAspectSource {

    private final EssentiaComponent essentia;
    private final EssentiaComponent.Transfers transfers;
    private final MachineColorState colorState = addComponent(new MachineColorState(this));

    @Override
    public MachineColorable.Tint machineTint() {
        return colorState.tint();
    }

    @Override
    public EssentiaComponent essentia() {
        return essentia;
    }

    private static final int POLL_INTERVAL = 10;
    // Transfusers retry an unsuccessful remote delivery after 200 ticks.
    private static final int REMOTE_OFFER_TICKS = 240;
    private final EssentiaRequests.Expirations remoteOffers = new EssentiaRequests.Expirations(REMOTE_OFFER_TICKS);
    private final int suction;
    private final int outputCapacity;
    private final String fullAction;
    private double committedPollution;

    public PipeEssentiaHatch(BlockPos position, BlockState state) {
        this(position, state, state.is(MachineRegistries.ESSENTIA_INPUT.get()));
    }

    private PipeEssentiaHatch(BlockPos position, BlockState state, boolean input) {
        super(MachineRegistries.PIPE_ESSENTIA_ENTITY.get(), position, state, ClientSync.VISUAL);
        transfers = new EssentiaComponent.Transfers(
                this,
                input,
                input ? EssentiaComponent.CAPACITY : Integer.MAX_VALUE,
                POLL_INTERVAL);
        essentia = addComponent(transfers.component());
        suction = MachineConfig.essentiaInputSuction();
        outputCapacity = MachineConfig.essentiaOutputCapacity();
        fullAction = MachineConfig.essentiaOutputFullAction();
    }

    @Override
    public long totalSpace() {
        return !essentia.input && essentia.live() ? remainingCapacity() : 0;
    }

    @Override
    public long overflowSpace() {
        if (essentia.input || !essentia.live()) {
            return 0;
        }
        return switch (fullAction) {
            case "spill_random" -> essentia.localSpace() - remainingCapacity();
            case "spill_all" -> Long.MAX_VALUE;
            default -> 0;
        };
    }

    private long remainingCapacity() {
        return Math.max(0, outputCapacity - essentia.localTotal());
    }

    @Override
    public RecipeResourceParticipant acquire(ResourceLocation key, long delta) {
        if (essentia.input || delta <= remainingCapacity() || fullAction.equals("spill_random")) {
            return transfers.reserve(key, delta);
        }
        if (!fullAction.equals("spill_all")) {
            throw new IllegalStateException("Essentia output exceeds hatch capacity");
        }
        long stored = remainingCapacity();
        var lease = transfers.reserveWithSpill(key, delta, stored);
        double excessPollution = (delta - stored) * fluxPerUnit(key);
        return commit -> {
            lease.resolve(commit);
            if (commit) {
                committedPollution += excessPollution;
            }
        };
    }

    private static double fluxPerUnit(ResourceLocation key) {
        return TTAspects.VITIUM.location().equals(key) ? 1.0 : 0.25;
    }

    @Override
    public long phialRecoveryLimit() {
        return essentia.input ? essentia.phialRecoveryLimit() : MachineConfig.MAX_ESSENTIA_OUTPUT_CAPACITY;
    }

    @Override
    public void dropContents() {
        if (!essentia.mutable()) {
            return;
        }
        long excess = Math.max(0, essentia.localTotal() - phialRecoveryLimit());
        essentia.dropContents();
        if (excess == 0) {
            return;
        }
        double pollution = 0;
        for (var key : essentia.localKeys()) {
            long spilled = -transfers.moveConduit(key, -Math.min(excess, essentia.localAmount(key)), false);
            pollution += spilled * fluxPerUnit(key);
            excess -= spilled;
            if (excess == 0) {
                break;
            }
        }
        if (pollution > 0) {
            AuraHelper.polluteAura(level, worldPosition, (float) pollution, true);
        }
    }

    @Override
    public void publish() {
        essentia.publish();
        if (committedPollution > 0) {
            float pollution = (float) committedPollution;
            committedPollution = 0;
            AuraHelper.polluteAura(level, worldPosition, pollution, true);
        }
    }

    @Override
    public boolean hasRequestSource() {
        for (var direction : Direction.values()) {
            if (supplyFrom(direction) != null) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean observedRequestSource(ReplenishmentProof proof) {
        var directions = Direction.values();
        var sources = new IEssentiaConduit[directions.length];
        boolean connected = false;
        for (int index = 0; index < directions.length; index++) {
            sources[index] = supplyFrom(directions[index]);
            connected |= sources[index] != null;
        }
        proof.observeConnection(this, connected, this::hasRequestSource, () -> {
            for (int index = 0; index < directions.length; index++) {
                if (supplyFrom(directions[index]) != sources[index]) {
                    return false;
                }
            }
            return true;
        });
        return connected;
    }

    @Override
    public long externalOfferExpiry(ResourceLocation key) {
        return remoteOffers.expiry(key);
    }

    @Override
    public long requestSupply(ResourceLocation key, long maximum) {
        if (maximum <= 0 || !essentia.input || !essentia.mutable()) {
            return 0;
        }
        var aspect = essentia.aspect(key);
        if (aspect == null) {
            return 0;
        }
        int limit = (int) Math.min(maximum, EssentiaComponent.CAPACITY);
        int found = 0;
        for (var direction : Direction.values()) {
            var pipe = supplyFrom(direction);
            if (pipe != null) {
                int remaining = limit - found;
                found += Math.clamp(pipe.extract(aspect, remaining, direction.getOpposite(), true), 0, remaining);
                if (found == limit) {
                    break;
                }
            }
        }
        return found;
    }

    private IEssentiaConduit supplyFrom(Direction direction) {
        var adjacent = worldPosition.relative(direction);
        if (!level.hasChunkAt(adjacent)) {
            return null;
        }
        var facing = direction.getOpposite();
        var pipe = level.getCapability(EssentiaCapabilities.CONDUIT, adjacent, facing);
        return pipe != null && pipe.connectsOn(facing) && pipe.releasesOn(facing) && pipe.pullThreshold() <= suction ? pipe : null;
    }

    @Override
    public void serverTick() {
        if (!essentia.input) {
            if (fullAction.equals("spill_random") && essentia.localTotal() > outputCapacity && essentia.mutable()) {
                var keys = essentia.localKeys();
                var key = keys.get(level.random.nextInt(keys.size()));
                transfers.moveConduit(key, -1, false);
                setChanged();
                AuraHelper.polluteAura(level, worldPosition, (float) fluxPerUnit(key), true);
            }
            return;
        }
        if (!essentia.mutable() || Math.floorMod(level.getGameTime() + worldPosition.asLong(), POLL_INTERVAL) != 0) {
            return;
        }
        // Reclaim stale hints incrementally even when no new transfuser visits.
        remoteOffers.pollExpired(level.getGameTime());
        var key = essentia.requested();
        if (key == null) {
            return;
        }
        var aspect = essentia.aspect(key);
        if (aspect != null) {
            int maximum = Math.min(8, essentia.deficit(key));
            for (var direction : Direction.values()) {
                if (maximum == 0) {
                    break;
                }
                var pipe = supplyFrom(direction);
                if (pipe == null) {
                    continue;
                }
                int limit = maximum;
                maximum -= (int) transfers
                        .exchange(key, limit, true, () -> pipe.extract(aspect, limit, direction.getOpposite(), false));
            }
        }
        essentia.rotateDemand(key);
    }

    @Override
    public int insert(Holder<IAspect> aspect, int amount, Direction side, boolean simulate) {
        var key = EssentiaComponent.identity(aspect);
        if (key == null || amount <= 0) {
            return 0;
        }
        int moved = (int) transfers.moveConduit(key, amount, simulate);
        if (!simulate && moved > 0) {
            setChanged();
        }
        return moved;
    }

    @Override
    public int roomFor(Holder<IAspect> aspect, Direction side) {
        return insert(aspect, Integer.MAX_VALUE, side, true);
    }

    @Override
    public int extract(Holder<IAspect> aspect, int amount, Direction side, boolean simulate) {
        var key = EssentiaComponent.identity(aspect);
        if (key == null || amount <= 0) {
            return 0;
        }
        int moved = (int) -transfers.moveConduit(key, -amount, simulate);
        if (!simulate && moved > 0) {
            setChanged();
        }
        return moved;
    }

    @Override
    public Holder<IAspect> heldAspect(Direction side) {
        return !essentia.input && essentia.live() && !essentia.localKeys().isEmpty() ? essentia
                .aspect(essentia.localKeys().getFirst()) : null;
    }

    @Override
    public int heldAmount(Direction side) {
        var key = EssentiaComponent.identity(heldAspect(side));
        return key == null ? 0 : (int) essentia.localAmount(key);
    }

    @Override
    public EssentiaPull pull(Direction side) {
        var key = essentia.input && essentia.mutable() ? essentia.requested() : null;
        var aspect = key == null ? null : essentia.aspect(key);
        return aspect == null ? EssentiaPull.NONE : EssentiaPull.of(aspect, suction);
    }

    @Override
    public int pullThreshold() {
        return 0;
    }

    @Override
    public boolean releasesOn(Direction side) {
        return !essentia.input;
    }

    @Override
    public boolean receivesOn(Direction side) {
        return essentia.input;
    }

    @Override
    public boolean connectsOn(Direction side) {
        return true;
    }

    @Override
    public AspectList getAspects() {
        var contents = AspectList.EMPTY;
        if (essentia.mutable()) {
            for (var key : essentia.localKeys()) {
                var aspect = essentia.aspect(key);
                if (aspect != null) {
                    contents = contents.add(aspect, (int) essentia.localAmount(key));
                }
            }
        }
        return contents;
    }

    @Override
    public void setAspects(AspectList aspects) {
        // Like Thaumaturge's essentia mirror, this view only allows transfers through
        // fill and drain.
    }

    @Override
    public boolean isBlocked() {
        return !essentia.mutable();
    }

    @Override
    public boolean accepts(Holder<IAspect> aspect) {
        return essentia.input && essentia.mutable() && essentia.localSpace() > 0 && EssentiaComponent.identity(aspect) != null;
    }

    @Override
    public int fill(Holder<IAspect> aspect, int amount) {
        if (amount <= 0 || !accepts(aspect)) {
            return amount;
        }
        // A remote transfuser has no adjacent conduit to discover. Only a real delivery
        // attempt identifies it as a possible source for this aspect.
        var key = EssentiaComponent.identity(aspect);
        long now = level.getGameTime();
        remoteOffers.pollExpired(now);
        if (remoteOffers.refresh(key, now)) {
            essentia.invalidateRequestProofs();
        }
        return amount - insert(aspect, amount, null, false);
    }

    @Override
    public boolean drain(Holder<IAspect> aspect, int amount) {
        return amount > 0 && extract(aspect, amount, null, true) == amount && extract(aspect, amount, null, false) == amount;
    }

    @Override
    public void clearOffers() {
        remoteOffers.clear();
    }
}
