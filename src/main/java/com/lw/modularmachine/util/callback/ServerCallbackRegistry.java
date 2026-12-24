package com.lw.modularmachine.util.callback;

import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Server-thread callbacks with lazy immutable snapshots. A domain hook precedes
 * each changed publication.
 */
public final class ServerCallbackRegistry<T> {

    private final Runnable beforePublish;
    private final Map<ResourceLocation, T> handlers = new LinkedHashMap<>();
    private Map<ResourceLocation, T> snapshot = Map.of();
    private List<Map.Entry<ResourceLocation, T>> orderedHandlers = List.of();

    public ServerCallbackRegistry(Runnable beforePublish) {
        this.beforePublish = Objects.requireNonNull(beforePublish, "beforePublish");
    }

    public boolean register(ResourceLocation id, T handler) {
        requireServer();
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(handler, "handler");
        if (id.toString().length() > 256) {
            throw new IllegalArgumentException("Server callback identifier is too long");
        }
        if (handlers.get(id) == handler) {
            return false;
        }
        changing();
        handlers.put(id, handler);

        return true;
    }

    public boolean remove(ResourceLocation id) {
        requireServer();
        if (!handlers.containsKey(id)) {
            return false;
        }
        changing();
        handlers.remove(id);

        return true;
    }

    public void invalidate(ResourceLocation id) {
        requireServer();
        if (!handlers.containsKey(id)) {
            throw new IllegalArgumentException("Unknown server callback handler: " + id);
        }
        beforePublish.run();
    }

    private void changing() {
        beforePublish.run();
        snapshot = null;
        orderedHandlers = null;
    }

    public T find(ResourceLocation id) {
        return handlers.get(id);
    }

    public Map<ResourceLocation, T> snapshot() {
        if (snapshot == null) {
            snapshot = Map.copyOf(handlers);
        }
        return snapshot;
    }

    public List<Map.Entry<ResourceLocation, T>> orderedSnapshot() {
        if (orderedHandlers == null) {
            orderedHandlers = snapshot().entrySet().stream().sorted(Comparator.comparing(entry -> entry.getKey().toString()))
                    .toList();
        }
        return orderedHandlers;
    }

    public boolean isEmpty() {
        return handlers.isEmpty();
    }

    public void clear() {
        handlers.clear();
        snapshot = Map.of();
        orderedHandlers = List.of();
    }

    public static MinecraftServer requireServer() {
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) {
            throw new IllegalStateException("Server callbacks require a running server");
        }
        ServerThreadGuard.require(server, "Server callback registration");

        return server;
    }
}
