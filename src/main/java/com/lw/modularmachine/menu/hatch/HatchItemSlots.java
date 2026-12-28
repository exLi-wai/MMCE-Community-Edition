package com.lw.modularmachine.menu.hatch;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.hatch.HatchFeatures;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.SlotSemantic;

import net.minecraft.network.FriendlyByteBuf;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Ordered item segments. Opening data carries counts, never client coordinates or item contents. */
public record HatchItemSlots(Map<String, SlotPlan.Segment> channels, SlotPlan plan, int count) {

    public record Size(int slots, int writable) {

        public Size {
            if (slots <= 0 || slots > MachineConfig.MAX_RETAINED_ITEM_BUS_SLOTS || writable < 0 || writable > MachineConfig.MAX_ITEM_BUS_SLOTS || writable > slots) {
                throw new IllegalArgumentException("Invalid item segment");
            }
        }
    }

    public static Optional<HatchItemSlots> tryCapture(MachineHatchBlockEntity hatch) {
        try {
            return Optional.of(capture(hatch));
        } catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
    }

    public static HatchItemSlots capture(MachineHatchBlockEntity hatch) {
        var sizes = new LinkedHashMap<String, Size>();
        for (var channel : hatch.hatchChannels()) {
            if (channel.kind().resource() == ResourceType.ITEM && channel.resources().schemaSupported()) {
                var inventory = channel.resources().inventory();
                sizes.put(channel.id(), new Size(inventory.getSlots(), channel.kind().isInput() ? inventory.writableSlots() : 0));
            }
        }
        return create(hatch.definition(), sizes);
    }

    public static HatchItemSlots create(HatchDefinition definition, Map<String, Size> sizes) {
        var segments = new ArrayList<SlotPlan.Segment>();
        var channels = new LinkedHashMap<String, SlotPlan.Segment>();
        long total = sizes.values().stream().mapToLong(Size::slots).sum();
        // Vanilla container clicks carry a signed short slot id.
        if (total + HatchFeatures.PLAYER_SLOTS > HatchFeatures.MAX_CONTAINER_SLOTS) {
            throw new IllegalArgumentException("Too many slots for a container");
        }
        int count = (int) total;
        var toPlayer = new SlotPlan.Route(count, count + 36, true);
        int start = 0;
        var toHatch = SlotPlan.NONE;
        for (var channel : definition.channels()) {
            var size = sizes.get(channel.id());
            if (size == null) {
                continue;
            }
            var kind = channel.spec().kind();
            if (kind.resource() != ResourceType.ITEM || kind.isInput() != (size.writable() > 0)) {
                throw new IllegalArgumentException("Invalid item channel");
            }
            var semantic = kind.isInput() ? SlotSemantic.INPUT : SlotSemantic.OUTPUT;
            int end = start + size.slots();
            int writable = kind.isInput() ? start + size.writable() : start;
            var segment = new SlotPlan.Segment(start, end, semantic, writable, toPlayer);
            segments.add(segment);
            channels.put(channel.id(), segment);
            if (kind.isInput() && toHatch == SlotPlan.NONE) {
                toHatch = new SlotPlan.Route(start, writable, false);
            }
            start = end;
        }
        if (start != count) {
            throw new IllegalArgumentException("Unknown item channel");
        }
        segments.add(new SlotPlan.Segment(count, count + 27, SlotSemantic.PLAYER_INVENTORY, count + 27, toHatch));
        segments.add(new SlotPlan.Segment(count + 27, count + 36, SlotSemantic.PLAYER_HOTBAR, count + 36, toHatch));
        return new HatchItemSlots(Collections.unmodifiableMap(channels), new SlotPlan(segments), count);
    }

    public void write(FriendlyByteBuf buffer) {
        buffer.writeVarInt(channels.size());
        channels.forEach((id, segment) -> {
            buffer.writeUtf(id, HatchFeatures.MAX_CHANNEL_ID_LENGTH);
            buffer.writeVarInt(segment.end() - segment.start());
            buffer.writeVarInt(segment.writableEnd() - segment.start());
        });
    }

    public static HatchItemSlots read(HatchDefinition definition, FriendlyByteBuf buffer) {
        int n = buffer.readVarInt();
        if (n < 0 || n > definition.channels().size() || n > SlotPlan.MAX_SEGMENTS - 2) {
            throw new IllegalArgumentException("Invalid channel count");
        }
        var sizes = new LinkedHashMap<String, Size>();
        for (int i = 0; i < n; i++) {
            String id = buffer.readUtf(HatchFeatures.MAX_CHANNEL_ID_LENGTH);
            var kind = definition.channel(id).orElseThrow().spec().kind();
            var size = new Size(buffer.readVarInt(), buffer.readVarInt());
            if (!kind.isInput() && size.writable() != 0 || sizes.putIfAbsent(id, size) != null) {
                throw new IllegalArgumentException("Invalid output or duplicate channel");
            }
        }
        return create(definition, sizes);
    }
}
