package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.BlockEntityComponent;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.configuration.ConfigurationData;
import com.lw.modularmachine.machine.configuration.ConfigurationSnapshot;
import com.lw.modularmachine.machine.configuration.ConfigurationSource;
import com.lw.modularmachine.machine.configuration.ConfigurationTarget;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import com.mojang.datafixers.util.Either;

import java.util.ArrayList;
import java.util.List;

/** One configuration-card transaction for a single-channel hatch. Cards cannot address individual channels. */
public record HatchCardConfiguration(ResourceHatchHost host) implements BlockEntityComponent, ConfigurationSource, ConfigurationTarget {

    public HatchCardConfiguration {
        if (host.hatchChannels().size() != 1) {
            throw new IllegalArgumentException("Hatch cards require a single channel");
        }
    }

    private InputGroupConfigurationData.Family groupFamily() {
        return host.resources().kind().resource() == ResourceType.ITEM ? InputGroupConfigurationData.Family.ITEM_GROUP : InputGroupConfigurationData.Family.FLUID_GROUP;
    }

    @Override
    public Either<List<ConfigurationData>, Component> captureConfiguration(ServerPlayer player) {
        var channel = host.resources();
        channel.assertMutationThread();
        if (!channel.schemaSupported()) {
            return Either.right(ConfigurationData.feedback("unavailable"));
        }
        var entries = new ArrayList<ConfigurationData>(2);
        if (host.inputGroup().canGroupInput()) {
            entries.add(new InputGroupConfigurationData(groupFamily(), host.inputGroup().number()));
        }
        if (channel.configuration().canConfigureAutoIo()) {
            entries.add(new AutoIoConfigurationData(channel.configuration().autoIoMask()));
        }
        return Either.left(List.copyOf(entries));
    }

    @Override
    public Preparation prepareConfiguration(ServerPlayer player, ConfigurationSnapshot saved) {
        var channel = host.resources();
        channel.assertMutationThread();
        var group = host.inputGroup();
        var io = channel.configuration();
        var number = saved.find(InputGroupConfigurationData.TYPE)
                .filter(value -> group.canGroupInput() && value.family() == groupFamily()).orElse(null);
        var faces = saved.find(AutoIoConfigurationData.TYPE).filter(value -> io.canConfigureAutoIo()).orElse(null);
        if (number == null && faces == null) {
            return Skip.INSTANCE;
        }
        if (!channel.schemaSupported()) {
            return new Rejected(ConfigurationData.incompatible());
        }
        long groupRevision = group.revision();
        long faceRevision = io.autoIoRevision();
        return new Exclusive(() -> {
            if (faces != null && !io.canSetAutoIoMask(faces.mask(), faceRevision)) {
                return ConfigurationData.incompatible();
            }
            if (number == null) {
                return io.setAutoIoMask(faces.mask()) ? ConfigurationData.feedback("applied_faces") : ConfigurationData.incompatible();
            }
            Runnable applyFaces = faces != null && faces.mask() != io.autoIoMask() ? () -> io.installAutoIoMask(faces.mask()) : null;
            if (!group.configure(number.number(), groupRevision, applyFaces)) {
                return ConfigurationData.incompatible();
            }
            return faces == null ? ConfigurationData.applied(number) : ConfigurationData.feedback("applied_group_faces");
        });
    }
}
