package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.machine.network.MachineNetworkPlatform;

import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Port registration order and IDs, frozen at startup after integrations are
 * installed.
 */
public final class PortBlockVariants {

    private static final Map<PortKind, PortBlockVariants> VARIANTS = new EnumMap<>(PortKind.class);

    static {
        for (var kind : PortKind.values()) {
            VARIANTS.put(kind, new PortBlockVariants(kind));
        }
    }

    private final Map<HatchTier, ResourceLocation> tiers;
    private final Optional<ResourceLocation> network;
    private final List<ResourceLocation> ids;

    private PortBlockVariants(PortKind kind) {
        var nativePorts = new LinkedHashMap<HatchTier, ResourceLocation>();
        if (kind.resource() != ResourceType.CHEMICAL || ChemicalPlatform.available()) {
            for (var tier : HatchTier.forResource(kind.resource())) {
                nativePorts
                        .put(tier, ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, kind.path() + "_" + tier.name()));
            }
        }
        tiers = Collections.unmodifiableMap(nativePorts);
        if (kind.resource() != ResourceType.ENERGY && MachineNetworkPlatform.available() && (kind.resource() != ResourceType.CHEMICAL || MachineNetworkPlatform.chemicalAvailable())) {
            String path = "me_" + kind.name().toLowerCase(Locale.ROOT) + "_bus";
            network = Optional.of(ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, path));
        } else {
            network = Optional.empty();
        }
        var blocks = new ArrayList<>(tiers.values());
        network.ifPresent(blocks::add);
        ids = List.copyOf(blocks);
    }

    public static PortBlockVariants forKind(PortKind kind) {
        return VARIANTS.get(kind);
    }

    /**
     * Collect one alias or literal. The caller supplies the source location for
     * invalid IDs.
     */
    public static boolean collectCandidate(String name, Set<ResourceLocation> result) {
        var port = PortKind.tryParseAlias(name);
        if (port != null) {
            result.addAll(forKind(port).ids);
            return true;
        }
        var id = ResourceLocation.tryParse(name);
        if (id == null) {
            return false;
        }
        result.add(id);
        return true;
    }

    public Map<HatchTier, ResourceLocation> tiers() {
        return tiers;
    }

    public Optional<ResourceLocation> network() {
        return network;
    }
}
