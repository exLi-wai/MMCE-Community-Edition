package com.lw.modularmachine.machine.controller.registration;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.AbstractPackResources;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.resources.IoSupplier;

import org.jetbrains.annotations.Nullable;

import java.io.InputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** A single open view of the dedicated controller and blueprint resources. */
final class DedicatedControllerPack extends AbstractPackResources {

    private final Snapshot snapshot;

    private DedicatedControllerPack(PackLocationInfo location, Snapshot snapshot) {
        super(location);
        this.snapshot = snapshot;
    }

    /** Both repositories reuse this startup snapshot across reloads. */
    static final class Snapshot implements Pack.ResourcesSupplier {

        private final IoSupplier<InputStream> metadata;
        private final Map<PackType, Index> indexes;

        Snapshot(IoSupplier<InputStream> metadata, Map<ResourceLocation, IoSupplier<InputStream>> assets, Map<ResourceLocation, IoSupplier<InputStream>> data) {
            this.metadata = metadata;
            indexes = Map.of(PackType.CLIENT_RESOURCES, new Index(assets), PackType.SERVER_DATA, new Index(data));
        }

        @Override
        public DedicatedControllerPack openPrimary(PackLocationInfo location) {
            return new DedicatedControllerPack(location, this);
        }

        @Override
        public DedicatedControllerPack openFull(PackLocationInfo location, Pack.Metadata metadata) {
            return new DedicatedControllerPack(location, this);
        }
    }

    private static final class Index {

        private final Map<ResourceLocation, IoSupplier<InputStream>> files;
        private final Set<String> namespaces;

        private Index(Map<ResourceLocation, IoSupplier<InputStream>> files) {
            this.files = Collections.unmodifiableMap(new LinkedHashMap<>(files));
            var names = new LinkedHashSet<String>();
            this.files.keySet().forEach(id -> names.add(id.getNamespace()));
            namespaces = Collections.unmodifiableSet(names);
        }
    }

    @Override
    @Nullable
    public IoSupplier<InputStream> getRootResource(String... path) {
        return path.length == 1 && PACK_META.equals(path[0]) ? snapshot.metadata : null;
    }

    @Override
    @Nullable
    public IoSupplier<InputStream> getResource(PackType type, ResourceLocation location) {
        return snapshot.indexes.get(type).files.get(location);
    }

    @Override
    public void listResources(PackType type, String namespace, String path, ResourceOutput output) {
        String prefix = path.isEmpty() ? "" : path + "/";
        snapshot.indexes.get(type).files.forEach((id, source) -> {
            if (id.getNamespace().equals(namespace) && id.getPath().startsWith(prefix)) {
                output.accept(id, source);
            }
        });
    }

    @Override
    public Set<String> getNamespaces(PackType type) {
        return snapshot.indexes.get(type).namespaces;
    }

    @Override
    public void close() {
        // The snapshot outlives each view. Only the caller owns open streams.
    }
}
