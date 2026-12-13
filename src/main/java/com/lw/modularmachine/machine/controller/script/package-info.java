/**
 * Internal controller script state and bounded visual snapshots.
 * ControllerScriptState remains the state owner; controlled replacements use
 * ControllerScriptStateOwner and the existing callback and revision guards.
 * Visual synchronization publishes derived snapshots without owning paid runs
 * or inventory. Public script contracts live in api.controller.
 */
package com.lw.modularmachine.machine.controller.script;
