package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.hatch.HatchTier;
import com.lw.modularmachine.block.HatchBlock;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.machine.network.MachineNetworkPlatform;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

/**
 * Hatch registration order and IDs, frozen at startup after integrations are
 * installed.
 */
public final class HatchBlockVariants {

    private static volatile Map<HatchKind, HatchBlockVariants> variants = catalog(Map.of());

    /** Publish once after block registration, before machine definitions are loaded on workers. */
    public static void installRegistered(Map<ResourceLocation, Block> registered) {
        variants = catalog(registered);
    }

    private static Map<HatchKind, HatchBlockVariants> catalog(Map<ResourceLocation, Block> registered) {
        var result = new EnumMap<HatchKind, HatchBlockVariants>(HatchKind.class);
        for (var kind : HatchKind.values()) {
            result.put(kind, new HatchBlockVariants(kind, registered));
        }
        return Map.copyOf(result);
    }

    private final HatchKind kind;
    private final Map<HatchTier, ResourceLocation> tiers;
    private final Optional<ResourceLocation> network;
    private final Map<ResourceLocation, Block> additional;
    private final List<ResourceLocation> ids;

    private HatchBlockVariants(HatchKind kind, Map<ResourceLocation, Block> registered) {
        this.kind = kind;
        var nativeHatches = new LinkedHashMap<HatchTier, ResourceLocation>();
        if (kind.resource() != ResourceType.CHEMICAL || ChemicalPlatform.available()) {
            for (var tier : HatchTier.forResource(kind.resource())) {
                nativeHatches
                        .put(tier, ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, tierPath(kind, tier)));
            }
        }
        tiers = Collections.unmodifiableMap(nativeHatches);
        if (kind.resource() != ResourceType.ENERGY && MachineNetworkPlatform.available() && (kind.resource() != ResourceType.CHEMICAL || MachineNetworkPlatform.chemicalAvailable())) {
            network = Optional.of(ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, networkPath(kind)));
        } else {
            network = Optional.empty();
        }
        var blocks = new ArrayList<>(tiers.values());
        network.ifPresent(blocks::add);
        var extra = new LinkedHashMap<ResourceLocation, Block>();
        registered.entrySet().stream()
                .filter(entry -> !blocks.contains(entry.getKey()) && entry.getValue() instanceof HatchBlock hatch && hatch.matchesAlias(kind))
                .sorted(Map.Entry.comparingByKey(Comparator.comparing(ResourceLocation::toString)))
                .forEachOrdered(entry -> extra.put(entry.getKey(), entry.getValue()));
        additional = Collections.unmodifiableMap(extra);
        blocks.addAll(additional.keySet());
        ids = List.copyOf(blocks);
    }

    public static String tierPath(HatchKind kind, HatchTier tier) {
        return kind.path() + "_" + tier.name();
    }

    public static String networkPath(HatchKind kind) {
        return "me_" + kind.name().toLowerCase(Locale.ROOT) + "_bus";
    }

    public static HatchBlockVariants forKind(HatchKind kind) {
        return variants.get(kind);
    }

    /**
     * Collect one alias or literal. The caller supplies the source location for
     * invalid IDs.
     */
    public static boolean collectCandidate(String name, Set<ResourceLocation> result) {
        return collectCandidate(name, (id, alias) -> result.add(id));
    }

    /** Report the declared alias before deduplication. A literal block ID has no alias. */
    public static boolean collectCandidate(String name, BiConsumer<ResourceLocation, HatchKind> result) {
        var hatch = HatchKind.tryParseAlias(name);
        if (hatch != null) {
            for (var id : forKind(hatch).ids()) {
                result.accept(id, hatch);
            }
            return true;
        }
        var id = ResourceLocation.tryParse(name);
        if (id == null) {
            return false;
        }
        result.accept(id, null);
        return true;
    }

    /** Tier order, optional network variant, then other matching blocks by full ID. */
    public List<ResourceLocation> ids() {
        return ids;
    }

    public Map<ResourceLocation, Block> additional() {
        return additional;
    }

    /** Main-thread only. Resolve lazily so assembly can charge one candidate per step. */
    public Stream<Block> blocks() {
        return ids.stream().map(id -> {
            var block = BuiltInRegistries.BLOCK.get(id);
            if (!(block instanceof HatchBlock hatch) || !hatch.matchesAlias(kind)) {
                throw new IllegalStateException("Missing or incompatible port variant: " + id);
            }

            return block;
        });
    }

    public Map<HatchTier, ResourceLocation> tiers() {
        return tiers;
    }

    public Optional<ResourceLocation> network() {
        return network;
    }
}
