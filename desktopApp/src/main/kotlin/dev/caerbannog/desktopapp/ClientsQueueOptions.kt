package dev.caerbannog.desktopapp

import dev.caerbannog.core.access.ClientsQueueChoice
import dev.caerbannog.ui.access.ClientsQueueOption

/** The picker entries of the Clients tab from what the loader read, in the loader's order. COMPILE-ONLY STUB (M10-07 part B step 2): step 3 carries `ClientsQueueChoice.kind` into the option. */
internal fun clientsQueueOptions(choices: List<ClientsQueueChoice>): List<ClientsQueueOption> = choices.map { ClientsQueueOption(it.vhost, it.name) }
