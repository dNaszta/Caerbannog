package dev.caerbannog.ui.access

import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.caerbannog.core.access.ClientsMode
import dev.caerbannog.core.access.ClientsScreen
import dev.caerbannog.core.access.ClientsState
import dev.caerbannog.core.access.ClientsTargetKind
import dev.caerbannog.core.access.ClientsTexts
import dev.caerbannog.core.access.ConnectedAge
import dev.caerbannog.core.access.ConnectionRowView
import dev.caerbannog.core.access.ConsumerRowView
import dev.caerbannog.core.access.MqttClientView
import dev.caerbannog.core.access.PublisherRowView
import dev.caerbannog.core.access.PublishersView
import dev.caerbannog.core.access.QueueView
import dev.caerbannog.core.access.SecretGuard
import dev.caerbannog.core.access.UserGroupView
import dev.caerbannog.ui.components.CenteredMessage
import dev.caerbannog.ui.components.SearchField
import dev.caerbannog.ui.connections.AppIcon
import dev.caerbannog.ui.connections.ConnectionIcon
import dev.caerbannog.ui.connections.SmallIconSize

/**
 * The Clients tab (`docs/ux/Access.dc.html`, frames `cl-*`): it draws the strings of [state] and decides none, so what is shown is what `toDisplayText()` copies. [events] has no method that
 * closes a connection or touches a queue message. The lists are lazy (a broker can have tens of thousands of connections); the scroll sits on the lists, where the content overflows, and the
 * header above them is plain. [nowMillis] is the clock of the "Connected" cells.
 *
 * Stable test tags: clientsScreen, clientsMessage, clientsDetail, clientsRetry, clientsContent (dimmed while stale), clientsVisibilityNotice, clientsModeUsers, clientsModeQueue,
 * clientsQueuePicker, clientsQueueOption:<vhost>:<name>, clientsFilter, clientsTotal, clientsReading, clientsSharedNameNotice, clientsHiddenNotice, clientsReadCutNotice,
 * clientsConsumersCutNotice, clientsLoading, clientsUserList, clientsScrollbar, clientsUserRow:<key>, clientsUserName|Connections|Channels|Consumers:<key>, clientsConnectionRow:<name>,
 * clientsConnectionLabel|Client|Connected:<name>, clientsDetailValue:<label>, clientsQueueList, clientsQueue, clientsConsumerRow:<tag>, clientsConsumerUser|Connection|Channel|Status:<tag>,
 * clientsPublishersLoading, clientsPublishersNote, clientsPublisherRow:<i>, clientsPublisherUser|Exchange|Routes:<i>, clientsPublishersCut, clientsPublishersUnknown, plus the banner tags
 * of the other tabs.
 */
@Composable
internal fun ClientsPage(
    state: ClientsState,
    events: ClientsEvents,
    queues: List<ClientsQueueOption>,
    nowMillis: Long,
    tab: AccessTab,
    onTab: (AccessTab) -> Unit,
) {
    when (val screen = state.screen) {
        ClientsScreen.NotConnected, ClientsScreen.Connecting -> CenteredMessage(text = state.message, tag = "clientsMessage")
        ClientsScreen.Locked -> MessageWithTabs(tab, onTab) {
            CenteredMessage(text = state.message, icon = AppIcon.Block, tag = "clientsMessage") { state.detail?.let { Detail(it) } }
        }
        is ClientsScreen.Failed -> MessageWithTabs(tab, onTab) {
            CenteredMessage(text = state.message ?: screen.reason, icon = AppIcon.Error, tag = "clientsMessage") {
                state.detail?.let { Detail(it) }
                state.action?.let { label ->
                    Button(onClick = events::retry, modifier = Modifier.testTag("clientsRetry").semantics { text = AnnotatedString(label) }) { Text(label) }
                }
            }
        }
        ClientsScreen.Loading, ClientsScreen.Loaded, ClientsScreen.Empty -> ClientsBody(state, events, queues, nowMillis, tab, onTab)
    }
}

@Composable
private fun Detail(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("clientsDetail"))
}

@Composable
private fun ClientsBody(state: ClientsState, events: ClientsEvents, queues: List<ClientsQueueOption>, nowMillis: Long, tab: AccessTab, onTab: (AccessTab) -> Unit) {
    Column(Modifier.fillMaxSize().testTag("clientsScreen").padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        AccessBanners(state.connectionBanner, state.refusalBanner, state.readErrorBanner, state.notEncrypted, state.action, events::retry)
        TabRow(tab, onTab)
        state.readOnlyNote?.let { ReadOnlyNote(it) }
        state.visibilityNotice?.let { Note(AppIcon.Info, it, "clientsVisibilityNotice") }
        val loading = state.screen is ClientsScreen.Loading
        // The mockup's empty frame draws neither the mode switch nor the filter: an empty broker has nothing to filter or choose.
        if (state.screen is ClientsScreen.Loaded) Controls(state, events, queues)
        Column(Modifier.weight(1f).fillMaxWidth().testTag("clientsContent").alpha(if (state.stale) 0.6f else 1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when {
                loading -> LoadingRows(state.message, "clientsLoading")
                state.screen is ClientsScreen.Empty -> {
                    Notices(state)
                    CenteredMessage(text = state.message, tag = "clientsMessage") { state.detail?.let { Detail(it) } }
                }
                else -> Lists(state, events, nowMillis)
            }
        }
    }
}

/** The mode switch and the user filter; both wrap onto another line at a narrow width (mockup, layout promises of M2-21). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Controls(state: ClientsState, events: ClientsEvents, queues: List<ClientsQueueOption>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ModeChip(MODE_USERS, "clientsModeUsers", state.mode == ClientsMode.ByUser, events::showUsers)
        QueuePickerChip(state.mode == ClientsMode.Queue, queues, events)
        SearchField(value = state.userFilter, placeholder = FILTER_PLACEHOLDER, tag = "clientsFilter", onSearch = events::setUserFilter)
    }
}

@Composable
private fun ModeChip(label: String, tag: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = if (selected) ({ ConnectionIcon(AppIcon.Check, SmallIconSize) }) else null,
        modifier = Modifier.testTag(tag),
    )
}

/** The "One queue or stream" chip is also the anchor of the queue list: the host gives the queues, the screen lists them and reports the one chosen. */
@Composable
private fun QueuePickerChip(selected: Boolean, queues: List<ClientsQueueOption>, events: ClientsEvents) {
    var open by remember { mutableStateOf(false) }
    Box {
        ModeChip(MODE_QUEUE, "clientsModeQueue", selected) {
            // The host reads the queue names now (lazily; never polled), the picker lists them as they arrive.
            events.queueModeChosen()
            open = true
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.testTag("clientsQueuePicker")) {
            queues.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (option.kind == ClientsTargetKind.Stream) {
                                Box(Modifier.testTag("clientsOptionStream:${option.vhost}:${option.name}")) { ConnectionIcon(AppIcon.Stream, SmallIconSize) }
                            }
                            Text(option.vhost, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(option.name, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
                        }
                    },
                    onClick = {
                        if (option.kind == ClientsTargetKind.Stream) events.chooseStream(option.vhost, option.name) else events.chooseQueue(option.vhost, option.name)
                        open = false
                    },
                    modifier = Modifier.testTag("clientsQueueOption:${option.vhost}:${option.name}"),
                )
            }
        }
    }
}

/** The one-line facts above a list: the broker's total, the progress of the pages, and the notices of what was hidden or cut. */
@Composable
private fun Notices(state: ClientsState) {
    if (state.mode == ClientsMode.ByUser) state.totalLine?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("clientsTotal")) }
    state.readingLine?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("clientsReading")) }
    state.sharedNameNotice?.let { Note(AppIcon.Info, it, "clientsSharedNameNotice") }
    state.hiddenNotice?.let { Note(AppIcon.VisibilityOff, it, "clientsHiddenNotice") }
    state.readCutNotice?.let { Note(AppIcon.Info, it, "clientsReadCutNotice") }
    state.consumersCutNotice?.let { Note(AppIcon.Info, it, "clientsConsumersCutNotice") }
}

@Composable
private fun ColumnScope.Lists(state: ClientsState, events: ClientsEvents, nowMillis: Long) {
    Notices(state)
    val queue = state.queue
    // Selection makes every cell copyable as displayed (mockup: "Cells are copyable as displayed").
    SelectionContainer(Modifier.weight(1f)) {
        val stream = state.stream
        when {
            state.mode == ClientsMode.Queue && stream != null -> StreamPanel(stream)
            state.mode == ClientsMode.Queue && queue != null -> QueueList(queue)
            else -> UserList(state.groups, state.mqtt, events, nowMillis)
        }
    }
}

// ---------------------------------------------------------------------------------------------- by user

@Composable
private fun UserList(groups: List<UserGroupView>, mqtt: List<MqttClientView>, events: ClientsEvents, nowMillis: Long) {
    val listState = rememberLazyListState()
    // One horizontal scroll state for every connection row: the table of a group moves as one (mockup: tables scroll sideways inside their frame).
    val sideways = rememberScrollState()
    Column(Modifier.fillMaxSize()) {
        UserHeader()
        Row(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(Modifier.weight(1f).fillMaxHeight().testTag("clientsUserList"), state = listState) {
                groups.forEachIndexed { index, group -> userItems(group, userKey(group, index), events, nowMillis, sideways) }
                // M10-07: the MQTT clients, a second view of connections listed above, below the users.
                if (mqtt.isNotEmpty()) item(key = "mqtt") { MqttSection(mqtt) }
            }
            VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.fillMaxHeight().testTag("clientsScrollbar"))
        }
        if (groups.any { it.expanded }) HorizontalScrollbar(rememberScrollbarAdapter(sideways), Modifier.fillMaxWidth())
    }
}

/** A user that is the hidden marker is told apart by position, as the vhost rows are (M10-02b). */
private fun userKey(group: UserGroupView, index: Int): String = if (group.user == SecretGuard.HIDDEN) "hidden:$index" else group.user

@Composable
private fun UserHeader() {
    Column {
        // The list has a scrollbar beside it; the header keeps the same width so the counts stand under their header cells.
        Row(Modifier.fillMaxWidth().padding(end = LocalScrollbarStyle.current.thickness).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(CHEVRON_WIDTH))
            HeaderText(USER_COLUMN, Modifier.weight(1f))
            HeaderText(CONNECTIONS_COLUMN, Modifier.width(COUNT_WIDTH))
            HeaderText(CHANNELS_COLUMN, Modifier.width(COUNT_WIDTH))
            HeaderText(CONSUMERS_COLUMN, Modifier.width(COUNT_WIDTH))
        }
        HorizontalDivider()
    }
}

@Composable
private fun HeaderText(text: String, modifier: Modifier) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

private fun LazyListScope.userItems(group: UserGroupView, key: String, events: ClientsEvents, nowMillis: Long, sideways: ScrollState) {
    item(key = "u:$key") { UserRow(group, key, events) }
    if (!group.expanded || group.rows.isEmpty()) return
    item(key = "h:$key") { ConnectionHeader(sideways) }
    group.rows.forEachIndexed { index, row ->
        item(key = "c:$key:$index") { ConnectionRow(row, nowMillis, events, sideways) }
        row.details?.let { details ->
            item(key = "d:$key:$index") {
                Column(Modifier.padding(start = CHEVRON_WIDTH + 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    details.forEach { line ->
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Text(line.label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(scaled(DETAIL_LABEL_WIDTH)))
                            Text(line.value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("clientsDetailValue:${line.label}"))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UserRow(group: UserGroupView, key: String, events: ClientsEvents) {
    Column {
        Row(
            Modifier.fillMaxWidth().clickable { events.toggleUser(group.user) }.padding(vertical = 10.dp).testTag("clientsUserRow:$key"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(CHEVRON_WIDTH)) { ConnectionIcon(if (group.expanded) AppIcon.ArrowDropDown else AppIcon.ChevronRight, SmallIconSize) }
            Text(group.user, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f).testTag("clientsUserName:$key"))
            Text(ClientsTexts.grouped(group.connections), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(COUNT_WIDTH).testTag("clientsUserConnections:$key"))
            Text(ClientsTexts.grouped(group.channels), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(COUNT_WIDTH).testTag("clientsUserChannels:$key"))
            Text(ClientsTexts.grouped(group.consumers), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(COUNT_WIDTH).testTag("clientsUserConsumers:$key"))
        }
        HorizontalDivider()
    }
}

/** Fixed columns grow with the font scale, so a big font does not break words inside a cell. */
@Composable
internal fun scaled(width: Dp): Dp = width * LocalDensity.current.fontScale

private class ColumnSpec(val label: String, val width: Dp)

private val CONNECTION_COLUMNS = listOf(
    ColumnSpec(CONNECTION_NAME_COLUMN, 150.dp), ColumnSpec(PEER_COLUMN, 130.dp), ColumnSpec(NODE_COLUMN, 120.dp), ColumnSpec(PROTOCOL_COLUMN, 95.dp), ColumnSpec(STATE_COLUMN, 75.dp),
    ColumnSpec(CONNECTED_COLUMN, 95.dp), ColumnSpec(CLIENT_COLUMN, 185.dp), ColumnSpec(TLS_COLUMN, 45.dp), ColumnSpec(AUTH_COLUMN, 70.dp),
)

@Composable
private fun ConnectionHeader(sideways: ScrollState) {
    Row(Modifier.padding(start = CHEVRON_WIDTH).horizontalScroll(sideways).padding(vertical = 6.dp)) {
        CONNECTION_COLUMNS.forEach { HeaderText(it.label, Modifier.width(scaled(it.width)).padding(end = 8.dp)) }
    }
}

@Composable
private fun ConnectionRow(row: ConnectionRowView, nowMillis: Long, events: ClientsEvents, sideways: ScrollState) {
    val c = row.connection
    val opened = row.details != null
    Row(
        Modifier.padding(start = CHEVRON_WIDTH).horizontalScroll(sideways).clickable { events.openConnection(if (opened) null else c.name) }.padding(vertical = 6.dp)
            .testTag("clientsConnectionRow:${c.name}"),
    ) {
        val cells = listOf(
            row.label to "clientsConnectionLabel:${c.name}",
            c.peer.orEmpty() to null,
            c.node.orEmpty() to null,
            c.protocol.orEmpty() to null,
            c.state.orEmpty() to null,
            (ConnectedAge.text(nowMillis, c.connectedAtMillis) ?: "") to "clientsConnectionConnected:${c.name}",
            row.client to "clientsConnectionClient:${c.name}",
            (if (c.tls) TLS_COLUMN else "") to null,
            c.authMechanism.orEmpty() to null,
        )
        cells.forEachIndexed { i, (text, tag) ->
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.width(scaled(CONNECTION_COLUMNS[i].width)).padding(end = 8.dp).let { if (tag != null) it.testTag(tag) else it },
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------- one queue

@Composable
private fun QueueList(queue: QueueView) {
    val listState = rememberLazyListState()
    Row(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxHeight().testTag("clientsQueueList"), state = listState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "q") {
                Row(Modifier.testTag("clientsQueue"), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    ConnectionIcon(AppIcon.Dns, SmallIconSize)
                    Text(queue.vhost, style = MaterialTheme.typography.titleSmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(queue.name, style = MaterialTheme.typography.titleSmall, fontFamily = FontFamily.Monospace)
                }
            }
            item(key = "ch") { SectionHeading(CONSUMERS_COLUMN, queue.consumers.size) }
            if (queue.consumers.isNotEmpty()) {
                item(key = "cth") { ConsumerHeader() }
                consumerItems(queue.consumers)
            }
            item(key = "ph") { SectionHeading(PUBLISHERS_HEADING, (queue.publishers as? PublishersView.Told)?.rows?.size) }
            publisherItems(queue.publishers)
        }
        VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.fillMaxHeight().testTag("clientsScrollbar"))
    }
}

@Composable
private fun SectionHeading(label: String, count: Int?) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        count?.let { Text(it.toString(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun ConsumerHeader() {
    Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            HeaderText(CONSUMER_TAG_COLUMN, Modifier.weight(1.2f))
            HeaderText(USER_COLUMN, Modifier.weight(1f))
            HeaderText(CONNECTION_COLUMN, Modifier.weight(1.7f))
            HeaderText(CHANNEL_COLUMN, Modifier.weight(0.85f))
            HeaderText(ACTIVE_COLUMN, Modifier.weight(1f))
        }
        HorizontalDivider()
    }
}

private fun LazyListScope.consumerItems(rows: List<ConsumerRowView>) {
    rows.forEachIndexed { index, c ->
        item(key = "co:$index") {
            Column {
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("clientsConsumerRow:${c.consumerTag}"), verticalAlignment = Alignment.CenterVertically) {
                    Text(c.consumerTag, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1.2f))
                    Text(c.user, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).testTag("clientsConsumerUser:${c.consumerTag}"))
                    Text(c.connection, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1.7f).testTag("clientsConsumerConnection:${c.consumerTag}"))
                    Text(c.channel, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(0.85f).testTag("clientsConsumerChannel:${c.consumerTag}"))
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        // Neutral, never red: "Not active" is a normal state of a single-active group.
                        if (c.active) ConnectionIcon(AppIcon.Check, SmallIconSize)
                        Text(c.status, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("clientsConsumerStatus:${c.consumerTag}"))
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

private fun LazyListScope.publisherItems(publishers: PublishersView) {
    when (publishers) {
        PublishersView.Loading -> item(key = "pl") {
            Text("loading...", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("clientsPublishersLoading"))
        }
        is PublishersView.Told -> {
            item(key = "pn") { Note(AppIcon.Info, publishers.note, "clientsPublishersNote") }
            item(key = "pth") { PublisherHeader() }
            publishers.rows.forEachIndexed { index, row -> item(key = "pr:$index") { PublisherRow(row, index) } }
            publishers.cutNote?.let { cut -> item(key = "pc") { Note(AppIcon.Info, cut, "clientsPublishersCut") } }
        }
        is PublishersView.Unknown -> item(key = "pu") { Note(AppIcon.Info, publishers.text, "clientsPublishersUnknown") }
    }
}

@Composable
private fun PublisherHeader() {
    Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            HeaderText(USER_COLUMN, Modifier.weight(1f))
            HeaderText(PUBLISHES_TO_COLUMN, Modifier.weight(1f))
            HeaderText(ROUTES_TO_COLUMN, Modifier.weight(1f))
        }
        HorizontalDivider()
    }
}

@Composable
private fun PublisherRow(row: PublisherRowView, index: Int) {
    Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("clientsPublisherRow:$index"), verticalAlignment = Alignment.CenterVertically) {
            Text(row.user, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).testTag("clientsPublisherUser:$index"))
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(EXCHANGE_WORD, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(row.exchange, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("clientsPublisherExchange:$index"))
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(QUEUE_WORD, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(row.routesTo, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("clientsPublisherRoutes:$index"))
            }
        }
        HorizontalDivider()
    }
}

/** An icon and one text that wraps beside it (the `weight` keeps the text inside the row at a narrow width or a big font). */
@Composable
private fun Note(icon: AppIcon, text: String, tag: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        ConnectionIcon(icon, SmallIconSize, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).testTag(tag))
    }
}

// Words of fixed fields drawn in docs/ux/Access.dc.html (frames cl-*); they label columns and carry no state.
private const val MODE_USERS = "By user"
private const val MODE_QUEUE = "One queue or stream"
private const val FILTER_PLACEHOLDER = "Filter by user"
private const val USER_COLUMN = "User"
private const val CONNECTIONS_COLUMN = "Connections"
private const val CHANNELS_COLUMN = "Channels"
private const val CONSUMERS_COLUMN = "Consumers"
private const val CONNECTION_NAME_COLUMN = "Connection name"
private const val PEER_COLUMN = "Peer"
private const val NODE_COLUMN = "Node"
private const val PROTOCOL_COLUMN = "Protocol"
private const val STATE_COLUMN = "State"
private const val CONNECTED_COLUMN = "Connected"
private const val CLIENT_COLUMN = "Client"
private const val TLS_COLUMN = "TLS"
private const val AUTH_COLUMN = "Auth"
private const val CONSUMER_TAG_COLUMN = "Consumer tag"
private const val CONNECTION_COLUMN = "Connection"
private const val CHANNEL_COLUMN = "Channel"
private const val ACTIVE_COLUMN = "Active"
private const val PUBLISHERS_HEADING = "Publishers"
private const val PUBLISHES_TO_COLUMN = "Publishes to"
private const val ROUTES_TO_COLUMN = "Which routes to"
private const val EXCHANGE_WORD = "exchange"
private const val QUEUE_WORD = "queue"
private val COUNT_WIDTH = 134.dp
private val CHEVRON_WIDTH = 28.dp
private val DETAIL_LABEL_WIDTH = 180.dp
