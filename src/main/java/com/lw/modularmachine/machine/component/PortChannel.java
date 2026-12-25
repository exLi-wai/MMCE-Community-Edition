package com.lw.modularmachine.machine.component;

/**
 * Internal live view of one channel. The host identifies the physical block,
 * while resources belong to this channel for the lifetime of that host.
 */
public interface PortChannel {

    String id();

    PortKind kind();

    PortSpec spec();

    ResourcePortHost host();

    ResourcePortComponent resources();
}
