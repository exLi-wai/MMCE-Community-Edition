/**
 * Internal detached capacity allocation algorithms and shared solver memory
 * admission. Each resumable cursor owns its proof state and releases its
 * retained memory when closed; the execution owner controls reuse and consumes
 * the resulting witness. These algorithms neither capture live inventories nor
 * authorize resource payment. Implementation collaborators and proof-limit test
 * constructors remain package-local.
 */
package com.lw.modularmachine.machine.recipe.allocation;
