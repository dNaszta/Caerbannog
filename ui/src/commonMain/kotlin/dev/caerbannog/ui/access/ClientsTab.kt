package dev.caerbannog.ui.access

import androidx.compose.runtime.Composable
import dev.caerbannog.core.access.ClientsState

/**
 * M10-06 part B contract (test developer, COMPILE-ONLY STUB: draws nothing until step 3). The Clients tab (`docs/ux/Access.dc.html`, frames `cl-*`): it draws the strings of [state] and
 * decides none. The full tag contract is the header of `ClientsTabUiTest`.
 */
@Composable
internal fun ClientsPage(state: ClientsState, events: ClientsEvents, queues: List<ClientsQueueOption>, tab: AccessTab, onTab: (AccessTab) -> Unit) = Unit
