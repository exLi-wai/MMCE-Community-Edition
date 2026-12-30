package com.lw.modularmachine.menu.module;

import net.minecraft.network.FriendlyByteBuf;

import java.util.Objects;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Only immutable snapshots are encoded. The handler retains its own domain checks. */
public final class MenuModule<S extends UiBindingSource, A> {

    /** An optional compact update relative to the last successfully published revision. */
    public interface DeltaState extends UiBindingSource {

        boolean canUpdateFrom(UiBindingSource previous);

        void writeDelta(FriendlyByteBuf buffer);

        DeltaState readDelta(FriendlyByteBuf buffer);
    }

    public record Snapshot<S extends UiBindingSource>(long revision, S value) {

        public Snapshot {
            Objects.requireNonNull(value);
            if (revision < 0) {
                throw new IllegalArgumentException("Negative module revision");
            }
        }
    }

    private final ModuleDescriptor descriptor;
    private final ModuleCodecRegistry.Type<S, A> type;
    private final Supplier<Snapshot<S>> capture;
    private final BooleanSupplier mayEdit;
    private final BiPredicate<Long, A> handler;

    MenuModule(ModuleDescriptor descriptor, ModuleCodecRegistry.Type<S, A> type, Supplier<Snapshot<S>> capture,
               BooleanSupplier mayEdit, BiPredicate<Long, A> handler) {
        this.descriptor = descriptor;
        this.type = type;
        this.capture = capture;
        this.mayEdit = mayEdit;
        this.handler = handler;
    }

    public ModuleDescriptor descriptor() {
        return descriptor;
    }

    Snapshot<S> snapshot() {
        return capture.get();
    }

    byte[] encode(Snapshot<S> snapshot) {
        return type.encodeState(snapshot.value());
    }

    boolean mayEdit() {
        return mayEdit.getAsBoolean();
    }

    boolean apply(int actionId, long expectedRevision, byte[] bytes) {
        A action;
        try {
            action = type.decodeAction(actionId, bytes);
        } catch (RuntimeException malformed) {
            return false;
        }
        return handler.test(expectedRevision, action);
    }
}
