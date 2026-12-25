package com.lw.modularmachine.blockentity.astralsorcery;

import com.lw.modularmachine.api.component.BlockEntityComponent;
import com.lw.modularmachine.api.recipe.KeyedAmountRecipeData;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceParticipant;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.component.StarlightInputTier;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.machine.recipe.resource.keyed.KeyedResourceHatch;
import com.lw.modularmachine.machine.recipe.resource.keyed.KeyedStock;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource.ReplenishmentProof;
import com.lw.modularmachine.menu.hatch.LegacyHatchMenu;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;

import hellfirepvp.astralsorcery.common.constellation.BaseConstellation;
import hellfirepvp.astralsorcery.common.constellation.level.LevelSkyHandler;
import hellfirepvp.astralsorcery.common.lib.RegistriesAS;
import hellfirepvp.astralsorcery.common.starlight.transmission.StarlightTransmissionPacket;
import hellfirepvp.astralsorcery.common.tile.base.TileEntityNetwork;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/** Internal stock and network-independent rules for both Astral nodes. */
public final class StarlightComponent implements KeyedResourceHatch, BlockEntityComponent.Staged {

    public interface Host extends KeyedResourceHatch.Host {

        @Override
        StarlightComponent keyedHatch();
    }

    private final TileEntityNetwork<?, TileEntityNetwork.Data> owner;
    private final Runnable markChanged;
    private long lastEmit = Long.MIN_VALUE;
    public static final ResourceLocation SKY = ResourceLocation.fromNamespaceAndPath("mmcece", "sky");
    public static final ResourceLocation UNATTUNED = ResourceLocation.fromNamespaceAndPath("mmcece", "unattuned");
    private final boolean input;
    private final KeyedStock stock;
    private final int capacity;
    private int leases;
    private boolean loading;
    private Thread restoreThread;
    private Runnable pendingInstall;

    StarlightComponent(TileEntityNetwork<?, TileEntityNetwork.Data> owner, BlockState state, boolean input, Runnable markChanged) {
        this.owner = owner;
        this.markChanged = markChanged;
        this.input = input;
        capacity = input ? MachineConfig.starlightInputCapacity(inputTier(state)) * 1_000 : 2_000_000;
        stock = new KeyedStock(capacity);
    }

    public static StarlightInputTier inputTier(BlockState state) {
        if (state.is(MachineRegistries.STARLIGHT_INPUT_BRILLIANT.get())) {
            return StarlightInputTier.BRILLIANT;
        }
        return state.is(MachineRegistries.STARLIGHT_INPUT_TRAIT.get()) ? StarlightInputTier.TRAIT : StarlightInputTier.BASIC;
    }

    public void openMenu(Player player) {
        LegacyHatchMenu.open(player, LegacyHatchMenu.Kind.STARLIGHT, owner, index -> {
            throw new IndexOutOfBoundsException(index);
        }, this::storedStarlight, () -> capacity, () -> (int) stock.amount(SKY), () -> (int) stock.amount(UNATTUNED));
    }

    public TileEntityNetwork<?, TileEntityNetwork.Data> owner() {
        return owner;
    }

    void tick(Consumer<ServerLevel> networkTick) {
        var server = liveLevel();
        if (server != null && mutable()) {
            networkTick.accept(server);
            if (input && Math.floorMod(server.getGameTime() + owner.getBlockPos().asLong(), 20) == 0) {
                refreshReceiverStock(server);
            }
        }
    }

    private void refreshReceiverStock(ServerLevel server) {
        boolean changed = stock.total() > 0;
        for (var key : stock.keys()) {
            stock.move(key, -Math.max(1, stock.amount(key) / 20), false);
        }
        int height = owner.getBlockPos().getY() - 40;
        if (height > 0 && server.dimensionType().hasSkyLight() && !server.isRaining() && server.canSeeSky(owner.getBlockPos().above()) && LevelSkyHandler.getContext(server).isPresent()) {
            int collection = Math.min(160_000, height * (server.isNight() ? 1_000 : 250));
            changed |= stock.move(SKY, collection, false) > 0;
        }
        if (changed) {
            publish();
        }
    }

    public static BaseConstellation constellation(ResourceLocation id) {
        return RegistriesAS.REGISTRY_CONSTELLATIONS.getOptional(id).orElse(null);
    }

    public static boolean active(ServerLevel level, ResourceLocation id) {
        var constellation = constellation(id);
        return constellation != null && LevelSkyHandler.getContext(level)
                .map(context -> context.getConstellationHandler().isCurrentlyActive(constellation)).orElse(false);
    }

    private ServerLevel liveLevel() {
        if (!(owner.getLevel() instanceof ServerLevel server)) {
            return null;
        }
        ServerThreadGuard.require(server, "Starlight hatch access");
        return !owner.isRemoved() && server.hasChunkAt(owner.getBlockPos()) && server.getBlockEntity(owner.getBlockPos()) == owner ? server : null;
    }

    private boolean mutable() {
        return !loading && liveLevel() != null && leases == 0 && !RecipeLifecyclePublisher.isDispatching();
    }

    @Override
    public Object resourceAddress() {
        return liveLevel() != null ? owner : null;
    }

    @Override
    public long available(ResourceLocation key) {
        return input && liveLevel() != null ? stock.amount(key) : 0;
    }

    @Override
    public List<ResourceLocation> inputKeys(ResourceLocation requested) {
        return KeyedAmountRecipeData.ANY_STARLIGHT.equals(requested) ? stock.keys() : List.of(requested);
    }

    @Override
    public long space(ResourceLocation key) {
        return totalSpace();
    }

    @Override
    public long totalSpace() {
        return !input && liveLevel() != null ? stock.space() : 0;
    }

    @Override
    public boolean watchInput(ReplenishmentProof proof) {
        stock.watchInput(proof);
        return true;
    }

    @Override
    public void watchOutput(ReplenishmentProof proof) {
        stock.watchOutput(proof);
    }

    @Override
    public void detach() {
        stock.invalidateProofs();
    }

    @Override
    public RecipeResourceParticipant acquire(ResourceLocation key, long delta) {
        if (loading || liveLevel() == null || RecipeLifecyclePublisher.isDispatching() || (input ? delta >= 0 : delta <= 0)) {
            throw new IllegalStateException("Starlight hatch cannot acquire this resource change");
        }
        var participant = stock.acquire(key, delta);
        leases++;
        return commit -> {
            try {
                participant.resolve(commit);
            } finally {
                leases--;
            }
        };
    }

    public int storedStarlight() {
        return (int) stock.total();
    }

    @Override
    public void publish() {
        markChanged.run();
    }

    @Override
    public void save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.put("starlight", stock.save());
    }

    @Override
    public void validateLoad() {
        if (owner.getLevel() instanceof ServerLevel server) {
            ServerThreadGuard.require(server, "Starlight hatch load");
        }
        if (loading || leases != 0 || owner.getLevel() instanceof ServerLevel && RecipeLifecyclePublisher.isDispatching()) {
            throw new IllegalStateException("Cannot replace reserved starlight");
        }
    }

    /**
     * Astral hosts dispatch their own load because they cannot extend
     * MMBaseBlockEntity.
     */
    void loadFromHost(CompoundTag tag, HolderLookup.Provider registries, Runnable restoreHost) {
        validateLoad();
        loading = true;
        try {
            restoreThread = Thread.currentThread();
            var prepared = prepareLoad(tag, registries);
            restoreHost.run();
            prepared.install().run();
            prepared.publish().run();
        } finally {
            restoreThread = null;
            pendingInstall = null;
            loading = false;
        }
    }

    @Override
    public PreparedLoad prepareLoad(CompoundTag tag, HolderLookup.Provider registries) {
        if (restoreThread != Thread.currentThread()) {
            throw new IllegalStateException("Starlight restore requires its host's validated load");
        }
        restoreThread = null;
        var install = stock.prepareLoad(tag.getCompound("starlight"), input ? Integer.MAX_VALUE : capacity);
        pendingInstall = install;
        return new PreparedLoad(() -> {
            if (pendingInstall != install) {
                throw new IllegalStateException("Expired starlight restore");
            }
            pendingInstall = null;
            install.run();
        }, stock::invalidateProofs);
    }

    static final class InitialData extends TileEntityNetwork.Data {

        InitialData() {
            super(0L, false, Map.of(), true);
        }
    }

    void receive(StarlightTransmissionPacket packet) {
        if (!mutable() || !Float.isFinite(packet.amount()) || packet.amount() <= 0) {
            return;
        }
        var key = packet.constellation() == null ? UNATTUNED : packet.constellation().getHolder()
                .flatMap(holder -> holder.unwrapKey()).map(ResourceKey::location).orElse(null);
        if (key != null && stock.move(key, Math.round((double) packet.amount() * 1_000), false) > 0) {
            publish();
        }
    }

    Optional<StarlightTransmissionPacket> emit() {
        if (!mutable() || lastEmit == owner.getLevel().getGameTime()) {
            return Optional.empty();
        }
        for (var key : stock.keys()) {
            var constellation = constellation(key);
            if (constellation == null && !UNATTUNED.equals(key)) {
                continue;
            }
            long debit = Math.min(stock.amount(key), 10_000L);
            if (debit > 0) {
                stock.move(key, -debit, false);
                lastEmit = owner.getLevel().getGameTime();
                publish();
                return Optional.of(new StarlightTransmissionPacket(constellation, debit / 1_000F));
            }
        }
        return Optional.empty();
    }
}
