/**
 * Internal immutable compilation, world detection and structure proofs.
 * Declaration parsing and reload preparation live in structure.definition.
 * StructureService owns catalog/registration publication; StructureLevelState
 * owns world indices; the scheduler and change router share those indices.
 * Registration owns final proof, interfaces and snapshot work. Pure workers
 * retain their permits until completion and never receive world objects.
 */
package com.lw.modularmachine.machine.structure;
