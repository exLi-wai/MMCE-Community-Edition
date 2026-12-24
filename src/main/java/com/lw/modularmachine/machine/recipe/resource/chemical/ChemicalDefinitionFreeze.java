package com.lw.modularmachine.machine.recipe.resource.chemical;

import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.search.ChemicalResourceKey;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CollectionTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Borrows the caller's private definition until completion. Native rows are
 * decoded, scaled, checked and encoded with the owner's remaining work; no
 * partially frozen fields are published or written into the borrowed
 * definition.
 */
final class ChemicalDefinitionFreeze implements RecipeResourceExecution.DefinitionFreeze {

    private enum Stage {
        ROOT,
        CATEGORY,
        ROW,
        PUBLISH,
        COMPLETE
    }

    private CompoundTag definition;
    private CompoundTag chemicals;
    private CompoundTag encodedChemicals = new CompoundTag();
    private CompoundTag frozen;
    private HolderLookup.Provider registries;
    private Stream<Tag> rowStream;
    private Iterator<Tag> rows;
    private ListTag encodedRows;
    private Map<ChemicalResourceKey, Long> totals = new HashMap<>();
    private final int instances;
    private Stage stage = Stage.ROOT;
    private Status status = Status.PENDING;
    private int category;
    private boolean closed;

    ChemicalDefinitionFreeze(CompoundTag definition, int instances, HolderLookup.Provider registries) {
        if (instances < 1) {
            throw new IllegalArgumentException("Chemical instances must be positive");
        }
        this.definition = Objects.requireNonNull(definition, "definition");
        this.registries = Objects.requireNonNull(registries, "registries");
        this.instances = instances;
    }

    @Override
    public Status status() {
        return status;
    }

    @Override
    public Progress advance(int budget) {
        if (closed) {
            throw new IllegalStateException("Chemical definition freeze is closed");
        }
        if (budget < 0) {
            throw new IllegalArgumentException("Negative Chemical definition freeze budget");
        }
        int used = 0;
        try {
            while (status == Status.PENDING && used < budget) {
                used++;
                switch (stage) {
                    case ROOT -> captureRoot();
                    case CATEGORY -> captureCategory();
                    case ROW -> freezeRow();
                    case PUBLISH -> publish();
                    case COMPLETE -> throw new IllegalStateException("Completed Chemical definition freeze");
                }
            }
            return new Progress(status, used);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private void captureRoot() {
        var value = definition.get("chemicals");
        definition = null;
        if (value == null) {
            publish();
            return;
        }
        if (!(value instanceof CompoundTag compound)) {
            throw new IllegalArgumentException("Chemical definition must be a compound");
        }
        chemicals = compound;
        stage = Stage.CATEGORY;
    }

    private void captureCategory() {
        String field = field();
        var value = chemicals.get(field);
        if (value == null) {
            nextCategory();
            return;
        }
        if (!(value instanceof CollectionTag<?> list)) {
            throw new IllegalArgumentException("Chemical " + field + " must be a list");
        }
        // NbtOps also accepts primitive array tags and unwraps heterogeneous-list
        // compound wrappers. Keep its lazy row view rather than narrowing listOf.
        rowStream = NbtOps.INSTANCE.getStream(value).getOrThrow();
        rows = rowStream.iterator();
        encodedRows = new ListTag();
        stage = Stage.ROW;
    }

    private void freezeRow() {
        if (!rows.hasNext()) {
            if (!encodedRows.isEmpty()) {
                encodedChemicals.put(field(), encodedRows);
            }
            rows = null;
            rowStream.close();
            rowStream = null;
            encodedRows = null;
            nextCategory();
            return;
        }
        var value = rows.next();
        if (!(value instanceof CompoundTag)) {
            throw new IllegalArgumentException("Chemical requirement must be a compound");
        }
        var ops = registries.createSerializationContext(NbtOps.INSTANCE);
        var scaled = ChemicalRequirement.CODEC.parse(ops, value).getOrThrow().scaled(instances);
        if (category != 1 || !scaled.ignoreOutputCheck()) {
            totals.merge(new ChemicalResourceKey(scaled.chemical(), scaled.selector()), scaled.amount(), Math::addExact);
        }
        var encoded = ChemicalRequirement.CODEC.encodeStart(ops, scaled).getOrThrow();
        if (!(encoded instanceof CompoundTag)) {
            throw new IllegalStateException("Chemical requirement did not encode as a compound");
        }
        encodedRows.add(encoded);
    }

    private void nextCategory() {
        totals = new HashMap<>();
        category++;
        stage = category == 4 ? Stage.PUBLISH : Stage.CATEGORY;
    }

    private String field() {
        return switch (category) {
            case 0 -> "inputs";
            case 1 -> "outputs";
            case 2 -> "per_tick";
            case 3 -> "per_tick_outputs";
            default -> throw new IllegalStateException("Invalid Chemical freeze category");
        };
    }

    private void publish() {
        if (!encodedChemicals.isEmpty()) {
            frozen = new CompoundTag();
            frozen.put("chemicals", encodedChemicals);
        }
        status = Status.READY;
        stage = Stage.COMPLETE;
        releaseScratch();
    }

    @Override
    public Optional<CompoundTag> frozenFields() {
        if (closed || status != Status.READY) {
            throw new IllegalStateException("Chemical definition freeze is incomplete or closed");
        }
        return Optional.ofNullable(frozen);
    }

    private void releaseScratch() {
        definition = null;
        chemicals = null;
        encodedChemicals = null;
        registries = null;
        if (rowStream != null) {
            rowStream.close();
            rowStream = null;
        }
        rows = null;
        encodedRows = null;
        totals = Map.of();
    }

    @Override
    public void close() {
        closed = true;
        status = Status.REJECTED;
        frozen = null;
        releaseScratch();
    }
}
