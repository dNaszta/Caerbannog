package dev.caerbannog.desktopapp

import dev.caerbannog.core.access.ClientsQueueChoice
import dev.caerbannog.ui.access.ClientsQueueOption

/** The picker entries of the Clients tab from what the loader read, in the loader's order. M10-07: `kind` is carried so the picker draws the stream icon and calls `chooseStream`. */
internal fun clientsQueueOptions(choices: List<ClientsQueueChoice>): List<ClientsQueueOption> = choices.map { ClientsQueueOption(it.vhost, it.name, it.kind) }
