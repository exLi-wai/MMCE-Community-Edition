/**
 * Internal factory-only search, execution and upgrade-source coordination. The
 * thread package owns scheduling and configuration revisions; the run package
 * owns paid runs and their persistence. Search, run and execution coordinators
 * consume these same objects. FactoryUpgradeSources owns factory discovery and
 * publication. Shared upgrade rules live in machine.upgrade. Unload and NBT
 * restore are distinct operations.
 */
package com.lw.modularmachine.machine.factory;
