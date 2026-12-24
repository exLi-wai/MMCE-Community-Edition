package com.lw.modularmachine.api.component;

import com.lw.modularmachine.machine.component.ResourceTypeRegistry;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

import java.util.Locale;
import java.util.Objects;

/**
 * Immutable resource identity. Quantities and access permissions belong to the
 * resource adapter.
 */
public final class ResourceType {

    public static final ResourceType ITEM = builtin("item", 0);
    public static final ResourceType FLUID = builtin("fluid", 1);
    public static final ResourceType ENERGY = builtin("energy", 2);
    public static final ResourceType CHEMICAL = builtin("chemical", 3);

    public static final ResourceType ENVIRONMENT = builtin("environment");
    public static final ResourceType LASER = builtin("laser");
    public static final ResourceType EMBER = builtin("ember");
    public static final ResourceType MANA = builtin("mana");
    public static final ResourceType AURA = builtin("aura");
    public static final ResourceType HEAT = builtin("heat");
    public static final ResourceType COMPRESSED_AIR = builtin("compressed_air");
    public static final ResourceType AURA_WORLD = builtin("aura_world");
    public static final ResourceType WILL = builtin("will");
    public static final ResourceType VIS = builtin("vis");
    public static final ResourceType FLUX = builtin("flux");
    public static final ResourceType LIFE_ESSENCE = builtin("life_essence");
    public static final ResourceType METEOR = builtin("meteor");
    public static final ResourceType ESSENTIA = builtin("essentia");
    public static final ResourceType STARLIGHT = builtin("starlight");
    public static final ResourceType CONSTELLATION = builtin("constellation");
    private final ResourceLocation id;
    private final String name;
    private final int ordinal;

    private ResourceType(ResourceLocation id, String name, int ordinal) {
        this.id = Objects.requireNonNull(id, "id");
        this.name = Objects.requireNonNull(name, "name");
        this.ordinal = ordinal;
    }

    private static ResourceType builtin(String name) {
        var id = ResourceLocation.fromNamespaceAndPath("mmcece", name);
        return new ResourceType(id, id.toString(), -1);
    }

    private static ResourceType builtin(String path, int ordinal) {
        var id = ResourceLocation.fromNamespaceAndPath("mmcece", path);
        return new ResourceType(id, path.toUpperCase(Locale.ROOT), ordinal);
    }

    /**
     * Register during Java integration setup, before resource definitions or wire
     * values are used.
     */
    public static ResourceType register(ResourceLocation id) {
        return ResourceTypeRegistry.register(new ResourceType(id, id.toString(), -1));
    }

    public ResourceLocation id() {
        return id;
    }

    /** Stable saved name; built-in names retain their original spelling. */
    public String name() {
        return name;
    }

    /**
     * Legacy built-in wire discriminator; extensions use the namespaced escape
     * value.
     */
    public int ordinal() {
        return ordinal;
    }

    public static ResourceType valueOf(String name) {
        return ResourceTypeRegistry.require(name);
    }

    public static ResourceType[] values() {
        return ResourceTypeRegistry.snapshot().toArray(ResourceType[]::new);
    }

    public void write(FriendlyByteBuf buffer) {
        ResourceTypeRegistry.requireRegistered(this);
        buffer.writeVarInt(ordinal);
        if (ordinal < 0) {
            buffer.writeResourceLocation(id);
        }
    }

    public static ResourceType read(FriendlyByteBuf buffer) {
        ResourceTypeRegistry.snapshot();
        int discriminator = buffer.readVarInt();
        if (discriminator == -1) {
            return ResourceTypeRegistry.require(buffer.readResourceLocation().toString());
        }
        return ResourceTypeRegistry.requireBuiltin(discriminator);
    }

    @Override
    public String toString() {
        return id.toString();
    }
}
