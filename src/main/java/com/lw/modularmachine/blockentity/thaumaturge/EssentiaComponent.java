package com.lw.modularmachine.blockentity.thaumaturge;

import com.lw.modularmachine.api.component.BlockEntityComponent;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceParticipant;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.machine.recipe.resource.keyed.KeyedRequestObservers;
import com.lw.modularmachine.machine.recipe.resource.keyed.KeyedResourceHatch;
import com.lw.modularmachine.machine.recipe.resource.keyed.KeyedStock;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource.ReplenishmentProof;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import com.leclowndu93150.thaumaturge.api.aspect.IAspect;
import com.leclowndu93150.thaumaturge.content.essentia.item.ComponentEssentia;
import com.leclowndu93150.thaumaturge.content.item.PhialItem;
import com.leclowndu93150.thaumaturge.registry.TTSounds;

import java.util.List;
import java.util.function.LongSupplier;
import java.util.function.ObjLongConsumer;

/** Internal shared essentia hatch state and block interaction entry points. */
public final class EssentiaComponent implements BlockEntityComponent.Staged {

    /**
     * Internal hatch dispatch. Direct ME and pipe overflow override only the
     * operations they own.
     */
    public interface Host extends KeyedResourceHatch {

        EssentiaComponent essentia();

        boolean hasRequestSource();

        boolean observedRequestSource(ReplenishmentProof proof);

        default long externalOfferExpiry(ResourceLocation key) {
            return Long.MIN_VALUE;
        }

        default void clearOffers() {}

        default Object resourceAddress() {
            return essentia().resourceAddress();
        }

        default long available(ResourceLocation key) {
            return essentia().available(key);
        }

        default long space(ResourceLocation key) {
            return essentia().space(key);
        }

        default long totalSpace() {
            return essentia().totalSpace();
        }

        default boolean watchInput(ReplenishmentProof proof) {
            return essentia().watchInput(proof);
        }

        default void watchOutput(ReplenishmentProof proof) {
            essentia().watchOutput(proof);
        }

        default boolean watchInputAmount(ReplenishmentProof proof) {
            return essentia().watchInputAmount(proof);
        }

        default long requestSpace() {
            return essentia().requestSpace();
        }

        default boolean canRequest(ResourceLocation key) {
            return essentia().canRequest(key);
        }

        default long outstandingRequest(ResourceLocation key, ReplenishmentProof proof) {
            return essentia().outstandingRequest(key, proof);
        }

        default long request(ResourceLocation key, long additional, ReplenishmentProof publisher) {
            return essentia().request(key, additional, publisher);
        }

        default boolean visitStoredAspects(ObjLongConsumer<Holder<IAspect>> visitor) {
            return essentia().visitStoredAspects(visitor);
        }

        default void dropContents() {
            essentia().dropContents();
        }

        default long phialRecoveryLimit() {
            return essentia().phialRecoveryLimit();
        }

        default void recoverContents() {
            essentia().recoverContents();
        }

        default boolean transferPhial(ItemStack held, Player player, InteractionHand hand) {
            return essentia().transferPhial(held, player, hand);
        }

        default void publish() {
            essentia().publish();
        }
    }

    private final MMBaseBlockEntity owner;
    private final Host host;
    private final int savedLimit;
    public static final int CAPACITY = 4096;
    private final KeyedStock stock;
    public final boolean input;
    private boolean transferring;
    private int reservations;
    private final EssentiaRequests demands;
    private final KeyedRequestObservers requestObservers = new KeyedRequestObservers();

    private <T extends MMBaseBlockEntity & Host> EssentiaComponent(T owner, boolean input, int capacity, int pollInterval) {
        this.owner = owner;
        this.host = owner;
        this.savedLimit = capacity;
        this.input = input;
        stock = new KeyedStock(capacity);
        demands = new EssentiaRequests(pollInterval);
    }

    public boolean transferring() {
        return transferring;
    }

    /**
     * Kept privately by the creating adapter. A component obtained from a host
     * cannot start or end a transfer, supply a delivery or retain a refund.
     */
    public static final class Transfers {

        private final EssentiaComponent component;

        public <T extends MMBaseBlockEntity & Host> Transfers(T owner, boolean input, int capacity, int pollInterval) {
            component = new EssentiaComponent(owner, input, capacity, pollInterval);
        }

        public EssentiaComponent component() {
            return component;
        }

        public RecipeResourceParticipant reserve(ResourceLocation key, long delta) {
            return component.reserve(key, delta, delta);
        }

        RecipeResourceParticipant reserveWithSpill(ResourceLocation key, long delta, long stored) {
            return component.reserve(key, delta, stored);
        }

        long moveConduit(ResourceLocation key, long delta, boolean simulate) {
            if (!component.mutable() || (component.input ? delta <= 0 : delta >= 0)) {
                return 0;
            }
            return component.moveLocalStock(key, component.input ? Math.min(delta, component.deficit(key)) : delta, simulate);
        }

        /** Hold the transfer guard across the external call and local settlement. */
        public long exchange(ResourceLocation key, long maximum, boolean receiving, LongSupplier operation) {
            if (!component.mutable() || maximum <= 0) {
                return 0;
            }
            long limit = receiving ? component.deficit(key) : component.localAmount(key);
            if (maximum > limit) {
                return 0;
            }
            component.transferring = true;
            try {
                long moved = operation.getAsLong();
                long delta = receiving ? moved : -moved;
                if (moved < 0 || moved > maximum || component.moveLocalStock(key, delta, false) != delta) {
                    throw new IllegalStateException("Invalid essentia transfer amount");
                }
                if (moved > 0) {
                    component.owner.setChanged();
                }
                return moved;
            } finally {
                component.transferring = false;
            }
        }

        /** An ME rollback still owes compensation if the original grid disappeared. */
        public void withNetworkTransfer(Runnable action) {
            if (!(component.owner.getLevel() instanceof ServerLevel server)) {
                throw new IllegalStateException("ME essentia transfer requires a server level");
            }
            ServerThreadGuard.require(server, "ME essentia transfer");
            if (!component.idle()) {
                throw new IllegalStateException("Essentia hatch is busy");
            }
            component.transferring = true;
            try {
                action.run();
            } finally {
                component.transferring = false;
            }
        }

        /** Compensation must not satisfy new delivery requests. */
        public void retainRefund(ResourceLocation key, long amount) {
            if (!component.transferring || amount <= 0 || component.stock.move(key, amount, false) != amount) {
                throw new IllegalStateException("ME essentia compensation reservation overflow");
            }
        }
    }

    public long localTotal() {
        return stock.total();
    }

    public long localSpace() {
        return stock.space();
    }

    public long localAmount(ResourceLocation key) {
        return stock.amount(key);
    }

    public List<ResourceLocation> localKeys() {
        return stock.keys();
    }

    public void invalidateStockProofs() {
        stock.invalidateProofs();
    }

    public Object resourceAddress() {
        return live() ? owner : null;
    }

    public long available(ResourceLocation key) {
        return input && live() ? stock.amount(key) : 0;
    }

    public long space(ResourceLocation key) {
        return host.totalSpace();
    }

    public long totalSpace() {
        return !input && live() ? stock.space() : 0;
    }

    public boolean watchInput(ReplenishmentProof proof) {
        stock.watchInput(proof);
        return true;
    }

    public void watchOutput(ReplenishmentProof proof) {
        stock.watchOutput(proof);
    }

    public boolean watchInputAmount(ReplenishmentProof proof) {
        if (!host.watchInput(proof)) {
            return false;
        }
        stock.watchOutput(proof);
        return true;
    }

    @Override
    public void detach() {
        stock.invalidateProofs();
        clearDemands();
    }

    public long requestSpace() {
        return input && mutable() ? unpromisedSpace() : 0;
    }

    public boolean canRequest(ResourceLocation key) {
        return input && mutable() && (host.externalOfferExpiry(key) >= owner.getLevel().getGameTime() || host.hasRequestSource());
    }

    public void invalidateRequestProofs() {
        requestObservers.invalidate();
    }

    public long outstandingRequest(ResourceLocation key, ReplenishmentProof proof) {
        if (!input || !live()) {
            return 0;
        }
        requestObservers.watch(key, proof);
        long pending = deficit(key);
        if (pending == 0) {
            return 0;
        }
        if (proof != null) {
            proof.observeExpiry(demands.expiry(key), owner.getLevel()::getGameTime);
        }
        long offerExpiry = host.externalOfferExpiry(key);
        if (offerExpiry >= owner.getLevel().getGameTime()) {
            if (proof != null) {
                proof.observeExpiry(offerExpiry, owner.getLevel()::getGameTime);
            }
            return pending;
        }
        boolean connected = proof == null ? host.hasRequestSource() : host.observedRequestSource(proof);
        return connected ? pending : 0;
    }

    public long request(ResourceLocation key, long additional, ReplenishmentProof publisher) {
        if (!input || !mutable() || additional <= 0 || stock.space() == 0) {
            return 0;
        }
        long accepted = demands.request(key, additional, stock.space(), owner.getLevel().getGameTime());
        if (accepted > 0) {
            requestObservers.changed(key, publisher);
        }
        return accepted;
    }

    private long unpromisedSpace() {
        return demands.space(stock.space(), owner.getLevel().getGameTime());
    }

    public ResourceLocation requested() {
        return stock.space() > 0 ? demands.first(owner.getLevel().getGameTime()) : null;
    }

    public int deficit(ResourceLocation key) {
        return Math.toIntExact(Math.min(demands.deficit(key, owner.getLevel().getGameTime()), stock.space()));
    }

    /**
     * Only actual deliveries retire outstanding demand. Paying from the buffer
     * cannot reopen it.
     */
    private long moveLocalStock(ResourceLocation key, long delta, boolean simulate) {
        long moved = stock.move(key, delta, simulate);
        if (!simulate && moved > 0 && input && demands.delivered(key, moved, owner.getLevel().getGameTime())) {
            requestObservers.changed(key, null);
        }
        return moved;
    }

    public void rotateDemand(ResourceLocation key) {
        demands.rotate(key);
    }

    /** Only pipe spill-all may reserve less local space than the recipe output. */
    private RecipeResourceParticipant reserve(ResourceLocation key, long delta, long stored) {
        if (!live() || RecipeLifecyclePublisher.isDispatching() || transferring || (input ? delta >= 0 || stored != delta : delta <= 0 || stored < 0 || stored > delta)) {
            throw new IllegalStateException("Essentia hatch cannot acquire this resource change");
        }
        reservations++;
        RecipeResourceParticipant lease;
        try {
            lease = stock.acquire(key, stored);
        } catch (RuntimeException | Error failure) {
            reservations--;
            throw failure;
        }
        return commit -> {
            try {
                lease.resolve(commit);
            } finally {
                reservations--;
            }
        };
    }

    public boolean live() {
        if (!(owner.getLevel() instanceof ServerLevel server)) {
            return false;
        }
        ServerThreadGuard.require(server, "Essentia hatch access");
        return !owner.isRemoved() && server.hasChunkAt(owner.getBlockPos()) && server.getBlockEntity(owner.getBlockPos()) == owner;
    }

    public boolean mutable() {
        return live() && idle();
    }

    private boolean idle() {
        return reservations == 0 && !transferring && !RecipeLifecyclePublisher.isDispatching();
    }

    public Holder<IAspect> aspect(ResourceLocation key) {
        return resolveAspect(owner.getLevel().registryAccess(), key);
    }

    /**
     * Server-thread view of committed contents. A false result means the inventory
     * is unavailable.
     */
    public boolean visitStoredAspects(ObjLongConsumer<Holder<IAspect>> visitor) {
        if (!mutable()) {
            return false;
        }
        for (var key : stock.keys()) {
            var type = aspect(key);
            if (type != null) {
                visitor.accept(type, stock.amount(key));
            }
        }
        return true;
    }

    void dropContents() {
        if (mutable()) {
            dropPhials();
        }
    }

    public long phialRecoveryLimit() {
        return stock.total();
    }

    private void dropPhials() {
        long budget = host.phialRecoveryLimit();
        for (var key : stock.keys()) {
            if (budget == 0) {
                break;
            }
            var aspect = aspect(key);
            if (aspect == null) {
                continue;
            }
            long remainder = -stock.move(key, -Math.min(stock.amount(key), budget), false);
            budget -= remainder;
            while (remainder > 0) {
                int amount = (int) Math.min(PhialItem.BASE_AMOUNT, remainder);
                var stack = PhialItem.makeFilled(aspect, amount);
                int count = amount == PhialItem.BASE_AMOUNT ? (int) Math.min(stack.getMaxStackSize(), remainder / amount) : 1;
                stack.setCount(count);
                Containers.dropItemStack(
                        owner.getLevel(),
                        owner.getBlockPos().getX(),
                        owner.getBlockPos().getY(),
                        owner.getBlockPos().getZ(),
                        stack);
                remainder -= (long) count * amount;
            }
        }
    }

    private void recoverContents() {
        if (mutable()) {
            dropPhials();
            clearDemands();
            owner.setChanged();
        }
    }

    private boolean transferPhial(ItemStack held, Player player, InteractionHand hand) {
        if (!mutable()) {
            return false;
        }
        var result = held.copyWithCount(1);
        var container = ComponentEssentia.phial(result);
        var contents = container.getAspects();
        ResourceLocation key;
        int delta;
        if (contents.isEmpty()) {
            var keys = stock.keys();
            if (keys.isEmpty()) {
                return false;
            }
            key = keys.getFirst();
            var aspect = aspect(key);
            if (aspect == null) {
                return false;
            }
            delta = -(int) Math.min(PhialItem.BASE_AMOUNT, stock.amount(key));
            container.setAspects(contents.add(aspect, -delta));
        } else {
            if (!input || contents.size() != 1) {
                return false;
            }
            var entry = contents.entries().getFirst();
            key = identity(entry.aspect());
            if (key == null) {
                return false;
            }
            // Manual stocking may use free space and promises for this aspect only.
            delta = (int) Math.min(entry.amount(), unpromisedSpace() + deficit(key));
            if (delta <= 0) {
                return false;
            }
            container.setAspects(contents.remove(entry.aspect(), delta));
        }
        transferring = true;
        try {
            if ((delta < 0 || !player.hasInfiniteMaterials()) && !exchangePhial(player, hand, held, result)) {
                return false;
            }
            moveLocalStock(key, delta, false);
            owner.setChanged();
            owner.getLevel().playSound(null, owner.getBlockPos(), TTSounds.JAR.get(), SoundSource.BLOCKS, 0.25F, 1);
        } finally {
            transferring = false;
        }
        return true;
    }

    private static boolean exchangePhial(Player player, InteractionHand hand, ItemStack held, ItemStack result) {
        if (held.getCount() == 1 && !player.hasInfiniteMaterials()) {
            player.setItemInHand(hand, result);
            return true;
        }
        // Inventory.add can discard overflow in creative. Reserve a real destination
        // for this one bottle before consuming its source or settling the hatch.
        var inventory = player.getInventory();
        int slot = inventory.getSlotWithRemainingSpace(result);
        if (slot < 0) {
            slot = inventory.getFreeSlot();
        }
        if (slot < 0 || !inventory.add(slot, result)) {
            return false;
        }
        held.consume(1, player);
        return true;
    }

    private void clearDemands() {
        demands.clear();
        requestObservers.invalidate();
        host.clearOffers();
    }

    public static Holder<IAspect> resolveAspect(HolderLookup.Provider registries, ResourceLocation key) {
        return registries.lookup(IAspect.REGISTRY_KEY)
                .flatMap(lookup -> lookup.get(ResourceKey.create(IAspect.REGISTRY_KEY, key)))
                .map(holder -> (Holder<IAspect>) holder).orElse(null);
    }

    public static ResourceLocation identity(Holder<IAspect> aspect) {
        return aspect == null ? null : aspect.unwrapKey().map(ResourceKey::location).orElse(null);
    }

    public void publish() {
        owner.setChanged();
    }

    @Override
    public void save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.put("essentia", stock.save());
    }

    @Override
    public void validateLoad() {
        if (owner.getLevel() instanceof ServerLevel server) {
            ServerThreadGuard.require(server, "Essentia hatch load");
            if (!idle()) {
                throw new IllegalStateException("Cannot replace reserved essentia stock");
            }
        }
    }

    @Override
    public PreparedLoad prepareLoad(CompoundTag tag, HolderLookup.Provider registries) {
        owner.claimComponentRestore(this);
        var install = stock.prepareLoad(tag.getCompound("essentia"), savedLimit);
        return new PreparedLoad(install, () -> {
            stock.invalidateProofs();
            clearDemands();
        });
    }
}
