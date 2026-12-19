/**
 * Internal KubeJS plugin discovery and whole-generation registration
 * coordination. The recipe package owns recipe conversion and declaration
 * capture; lifecycle owns recipe event and failure-policy adapters. The other
 * responsibility packages own their machine, smart-interface, upgrade and
 * client declarations and callbacks. Registration generations own closing and
 * validity; builders own one declaration. Callbacks publish only with a valid
 * prepared catalog and do not choose transaction outcomes or create a second
 * production engine.
 */
package com.lw.modularmachine.integration.kubejs;
