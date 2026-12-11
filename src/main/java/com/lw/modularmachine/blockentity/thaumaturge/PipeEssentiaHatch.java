package com.lw.modularmachine.blockentity.thaumaturge;

import com.leclowndu93150.thaumaturge.api.aspect.AspectList;
import com.leclowndu93150.thaumaturge.api.aspect.IAspect;
import com.leclowndu93150.thaumaturge.api.aspect.IAspectSource;
import com.leclowndu93150.thaumaturge.api.aspect.TTAspects;
import com.leclowndu93150.thaumaturge.api.aura.AuraHelper;
import com.leclowndu93150.thaumaturge.api.essentia.EssentiaCapabilities;
import com.leclowndu93150.thaumaturge.api.essentia.EssentiaPull;
import com.leclowndu93150.thaumaturge.api.essentia.IEssentiaConduit;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceParticipant;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource.ReplenishmentProof;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;

public final class PipeEssentiaHatch extends EssentiaHatch implements IEssentiaConduit, IAspectSource {
  private static final int SUCTION = 64;
  // Transfusers retry an unsuccessful remote delivery after 200 ticks.
  private static final int REMOTE_OFFER_TICKS = 240;
  private static final int MAX_REMOTE_OFFERS = 64;
  private final Map<ResourceLocation, Long> remoteOffers = new HashMap<>();
  private final int outputCapacity;
  private final String fullAction;
  private double committedPollution;

  public PipeEssentiaHatch(BlockPos position, BlockState state) {
    this(position, state, state.is(MachineRegistries.ESSENTIA_INPUT.get()));
  }

  private PipeEssentiaHatch(BlockPos position, BlockState state, boolean input) {
    super(MachineRegistries.PIPE_ESSENTIA_ENTITY.get(), position, state, input, input ? CAPACITY : Integer.MAX_VALUE);
    outputCapacity = MachineConfig.essentiaOutputCapacity();
    fullAction = MachineConfig.essentiaOutputFullAction();
  }

  @Override
  protected int savedAmountLimit() {
    // Random spills drain overfilled stock over time, including across restarts or
    // mode changes.
    return input ? CAPACITY : Integer.MAX_VALUE;
  }

  @Override
  public long totalSpace() {
    return !input && live() ? remainingCapacity() : 0;
  }

  @Override
  public long overflowSpace() {
    if (input || !live()) {
      return 0;
    }
    return switch (fullAction) {
      case "spill_random" -> stock.space() - remainingCapacity();
      case "spill_all" -> Long.MAX_VALUE;
      default -> 0;
    };
  }

  private long remainingCapacity() {
    return Math.max(0, outputCapacity - stock.total());
  }

  @Override
  protected RecipeResourceParticipant acquireStock(ResourceLocation key, long delta) {
    if (input || delta <= remainingCapacity() || fullAction.equals("spill_random")) {
      return super.acquireStock(key, delta);
    }
    if (!fullAction.equals("spill_all")) {
      throw new IllegalStateException("Essentia output exceeds hatch capacity");
    }
    long stored = remainingCapacity();
    var lease = super.acquireStock(key, stored);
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
  protected long phialRecoveryLimit() {
    return input ? super.phialRecoveryLimit() : MachineConfig.MAX_ESSENTIA_OUTPUT_CAPACITY;
  }

  @Override
  public void dropContents() {
    long excess = Math.max(0, stock.total() - phialRecoveryLimit());
    super.dropContents();
    if (excess == 0) {
      return;
    }
    double pollution = 0;
    for (var key : stock.keys()) {
      long spilled = -stock.move(key, -Math.min(excess, stock.amount(key)), false);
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
    super.publish();
    if (committedPollution > 0) {
      float pollution = (float) committedPollution;
      committedPollution = 0;
      AuraHelper.polluteAura(level, worldPosition, pollution, true);
    }
  }

  @Override
  protected boolean hasRequestSource() {
    for (var direction : Direction.values()) {
      if (supplyFrom(direction) != null) {
        return true;
      }
    }
    return false;
  }

  @Override
  protected boolean observedRequestSource(ReplenishmentProof proof) {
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
  protected long externalOfferExpiry(ResourceLocation key) {
    return remoteOffers.getOrDefault(key, Long.MIN_VALUE);
  }

  @Override
  public long requestSupply(ResourceLocation key, long maximum) {
    if (maximum <= 0 || !input || !mutable()) {
      return 0;
    }
    var aspect = aspect(key);
    if (aspect == null) {
      return 0;
    }
    int limit = (int) Math.min(maximum, CAPACITY);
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
    return pipe != null
        && pipe.connectsOn(facing)
        && pipe.releasesOn(facing)
        && pipe.pullThreshold() <= SUCTION ? pipe : null;
  }

  @Override
  public void tickHatch() {
    if (!input) {
      if (fullAction.equals("spill_random") && stock.total() > outputCapacity && mutable()) {
        var keys = stock.keys();
        var key = keys.get(level.random.nextInt(keys.size()));
        stock.move(key, -1, false);
        setChanged();
        AuraHelper.polluteAura(level, worldPosition, (float) fluxPerUnit(key), true);
      }
      return;
    }
    if (!mutable() || Math.floorMod(level.getGameTime() + worldPosition.asLong(), 10) != 0) {
      return;
    }
    var key = requested();
    if (key == null) {
      return;
    }
    var aspect = aspect(key);
    if (aspect != null) {
      int maximum = Math.min(8, deficit(key));
      for (var direction : Direction.values()) {
        if (maximum == 0) {
          break;
        }
        var pipe = supplyFrom(direction);
        if (pipe == null) {
          continue;
        }
        transferring = true;
        try {
          int extracted = pipe.extract(aspect, maximum, direction.getOpposite(), false);
          if (extracted < 0 || extracted > maximum || moveLocalStock(key, extracted, false) != extracted) {
            throw new IllegalStateException("Invalid essentia pipe transfer amount");
          }
          if (extracted > 0) {
            maximum -= extracted;
            setChanged();
          }
        } finally {
          transferring = false;
        }
      }
    }
    rotateDemand(key);
  }

  @Override
  public int insert(Holder<IAspect> aspect, int amount, Direction side, boolean simulate) {
    var key = identity(aspect);
    if (!input || !mutable() || key == null || amount <= 0) {
      return 0;
    }
    int moved = (int) moveLocalStock(key, Math.min(amount, deficit(key)), simulate);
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
    var key = identity(aspect);
    if (input || !mutable() || key == null || amount <= 0) {
      return 0;
    }
    int moved = (int) -stock.move(key, -amount, simulate);
    if (!simulate && moved > 0) {
      setChanged();
    }
    return moved;
  }

  @Override
  public Holder<IAspect> heldAspect(Direction side) {
    return !input && live() && !stock.keys().isEmpty() ? aspect(stock.keys().getFirst()) : null;
  }

  @Override
  public int heldAmount(Direction side) {
    var key = identity(heldAspect(side));
    return key == null ? 0 : (int) stock.amount(key);
  }

  @Override
  public EssentiaPull pull(Direction side) {
    var key = input && mutable() ? requested() : null;
    var aspect = key == null ? null : aspect(key);
    return aspect == null ? EssentiaPull.NONE : EssentiaPull.of(aspect, SUCTION);
  }

  @Override
  public int pullThreshold() {
    return 0;
  }

  @Override
  public boolean releasesOn(Direction side) {
    return !input;
  }

  @Override
  public boolean receivesOn(Direction side) {
    return input;
  }

  @Override
  public boolean connectsOn(Direction side) {
    return true;
  }

  @Override
  public AspectList getAspects() {
    var contents = AspectList.EMPTY;
    if (mutable()) {
      for (var key : stock.keys()) {
        var aspect = aspect(key);
        if (aspect != null) {
          contents = contents.add(aspect, (int) stock.amount(key));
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
    return !mutable();
  }

  @Override
  public boolean accepts(Holder<IAspect> aspect) {
    return input && mutable() && stock.space() > 0 && identity(aspect) != null;
  }

  @Override
  public int fill(Holder<IAspect> aspect, int amount) {
    if (amount <= 0 || !accepts(aspect)) {
      return amount;
    }
    // A remote transfuser has no adjacent conduit to discover. Only a real delivery
    // attempt identifies it as a possible source for this aspect.
    var key = identity(aspect);
    long now = level.getGameTime();
    if (remoteOffers.size() >= MAX_REMOTE_OFFERS && !remoteOffers.containsKey(key)) {
      remoteOffers.values().removeIf(expires -> expires < now);
    }
    if (remoteOffers.size() < MAX_REMOTE_OFFERS || remoteOffers.containsKey(key)) {
      Long previous = remoteOffers.put(key, now + REMOTE_OFFER_TICKS);
      if (previous == null || previous < now) {
        invalidateRequestProofs();
      }
    }
    return amount - insert(aspect, amount, null, false);
  }

  @Override
  public boolean drain(Holder<IAspect> aspect, int amount) {
    return amount > 0
        && extract(aspect, amount, null, true) == amount
        && extract(aspect, amount, null, false) == amount;
  }

  @Override
  protected void clearDemands() {
    super.clearDemands();
    remoteOffers.clear();
  }

  @Override
  public void setRemoved() {
    remoteOffers.clear();
    super.setRemoved();
  }

  @Override
  public void onChunkUnloaded() {
    remoteOffers.clear();
    super.onChunkUnloaded();
  }
}
