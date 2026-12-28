package com.lw.modularmachine.machine.controller.script;

import com.lw.modularmachine.ModularMachine;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.function.BiConsumer;

/** Bounded client presentation copy; it never replaces server script state. */
public record ControllerVisualData(ResourceLocation machine, long revision, String customData) {

    private static final String KEY = "controller_visual_data";
    private static final int SCHEMA = 1;

    public ControllerVisualData {
        if (machine == null || revision < 0) {
            throw new IllegalArgumentException("Invalid controller visual data");
        }
        customData = ControllerScriptDataValues.canonicalData(customData);
    }

    public static CompoundTag save(CompoundTag tag, ControllerScriptStateOwner owner) {
        var data = new CompoundTag();
        data.putInt("schema", SCHEMA);
        data.putString("machine", owner.structureMachineId().toString());
        var state = owner.scriptState().snapshot();
        data.putLong("revision", state.revision());
        data.putByteArray(
                "custom_data",
                (owner.scriptStateAvailable() ? state.customData() : "{}").getBytes(StandardCharsets.UTF_8));
        tag.put(KEY, data);
        return tag;
    }

    public static void applyClientTag(BlockEntity controller, CompoundTag tag, ControllerVisualData previous, ResourceLocation machine, BiConsumer<ControllerVisualData, ResourceLocation> install) {
        var next = load(tag);
        install.accept(next, next == null ? machine : next.machine());
        if (!Objects.equals(previous, next)) {
            controller.requestModelDataUpdate();
            var state = controller.getBlockState();
            controller.getLevel().sendBlockUpdated(controller.getBlockPos(), state, state, Block.UPDATE_IMMEDIATE);
        }
    }

    public static ControllerVisualData load(CompoundTag tag) {
        if (!tag.contains(KEY, Tag.TAG_COMPOUND)) {
            return null;
        }
        var data = tag.getCompound(KEY);
        if (data.getInt("schema") != SCHEMA || !data.contains("machine", Tag.TAG_STRING) || !data.contains("revision", Tag.TAG_LONG) || !data.contains("custom_data", Tag.TAG_BYTE_ARRAY)) {
            return null;
        }
        try {
            byte[] bytes = data.getByteArray("custom_data");
            if (bytes.length > ControllerScriptDataValues.MAX_BYTES) {
                return null;
            }
            String customData = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();

            return new ControllerVisualData(
                    ResourceLocation.parse(data.getString("machine")),
                    data.getLong("revision"),
                    customData);
        } catch (RuntimeException | CharacterCodingException invalid) {
            ModularMachine.LOGGER.warn("Ignoring invalid controller visual data for {} ({})", data.getString("machine"), invalid.getMessage());
            return null;
        }
    }
}
