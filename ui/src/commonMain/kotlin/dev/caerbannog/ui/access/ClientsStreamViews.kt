package dev.caerbannog.ui.access

import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.caerbannog.core.access.ClientsTexts
import dev.caerbannog.core.access.MqttClientView
import dev.caerbannog.core.access.StreamClientsView
import dev.caerbannog.core.access.StreamConsumerView
import dev.caerbannog.core.access.StreamPublisherView
import dev.caerbannog.core.access.StreamTargetView
import dev.caerbannog.core.streams.StreamClientsTexts
import dev.caerbannog.ui.connections.AppIcon
import dev.caerbannog.ui.connections.ConnectionIcon
import dev.caerbannog.ui.connections.SmallIconSize

/*
 * M10-07 part B: the stream panel (`cl-stream`, `cl-noplugin`, the deleted-stream frame) and the MQTT section (`cl-mqtt`) of the Clients tab. They draw the display text of the state
 * and decide nothing. The tables are plain columns inside a sideways scroll (a stream has few clients, so no lazy list); header cells never wrap, so no header breaks inside a word at a
 * narrow window or a big font (rule of M10-06d, applied to these tables only). Nothing here closes, gets, consumes, acknowledges or purges anything.
 *
 * Tags: clientsStream, clientsStreamLoading, clientsStreamPluginMissing, clientsStreamGone, clientsStreamPublishers|Consumers, clientsStreamPublishers|ConsumersCount,
 * clientsStreamPublisherRow:<i> with clientsStreamPublisherReference|Connection|User|Published:<i>, clientsStreamConsumerRow:<i> with clientsStreamConsumerName|Connection|User|Offset:<i>,
 * clientsStreamScrollbar (one per table), clientsMqtt, clientsMqttCount, clientsMqttRow:<i> with clientsMqttUser|Label|Peer|Protocol|Tls:<i>.
 */

/** The stream chosen in the picker: its name, then the two tables, or one neutral sentence in place of them. */
@Composable
internal fun StreamPanel(target: StreamTargetView) {
    val listState = rememberLazyListState()
    // One sideways position for both tables, as the connection rows of a user group share one.
    val sideways = rememberScrollState()
    Row(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxHeight().testTag("clientsStream"), state = listState, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item(key = "sh") {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    ConnectionIcon(AppIcon.Stream, SmallIconSize)
                    Text(target.vhost, style = MaterialTheme.typography.titleSmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(target.name, style = MaterialTheme.typography.titleSmall, fontFamily = FontFamily.Monospace)
                }
            }
            when (val clients = target.clients) {
                StreamClientsView.Loading -> item(key = "sl") {
                    Text(LOADING_TEXT, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("clientsStreamLoading"))
                }
                is StreamClientsView.PluginMissing -> item(key = "sp") { PluginMissingBlock(clients.text) }
                is StreamClientsView.Gone -> item(key = "sg") { StreamNote(AppIcon.Info, clients.text, "clientsStreamGone") }
                is StreamClientsView.Rows -> {
                    item(key = "pt") { PublishersTable(clients.publishers, sideways) }
                    item(key = "ct") { ConsumersTable(clients.consumers, sideways) }
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.fillMaxHeight())
    }
}

/** A neutral sentence with an icon: a fact of the broker, not an error (no banner colour, no retry). */
@Composable
private fun StreamNote(icon: AppIcon, text: String, tag: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        ConnectionIcon(icon, SmallIconSize, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).testTag(tag))
    }
}

/** `cl-noplugin`: the block of the stream screen (M2-06): secondary container, rounded, no error colour, no retry. The text is exactly the state's. */
@Composable
private fun PluginMissingBlock(text: String) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            ConnectionIcon(AppIcon.Extension, SmallIconSize, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.weight(1f).testTag("clientsStreamPluginMissing"))
        }
    }
}

private class TableColumn(val label: String, val width: Dp, val end: Boolean = false)

@Composable
private fun tableWidth(columns: List<TableColumn>): Dp = columns.fold(0.dp) { sum, c -> sum + scaled(c.width) }

private val STREAM_PUBLISHER_COLUMNS = listOf(
    TableColumn(REFERENCE_HEADER, 170.dp), TableColumn(CONNECTION_HEADER, 300.dp), TableColumn(USER_HEADER, 170.dp), TableColumn(PUBLISHED_HEADER, 120.dp, end = true),
)

private val STREAM_CONSUMER_COLUMNS = listOf(
    TableColumn(CONSUMER_HEADER, 170.dp), TableColumn(CONNECTION_HEADER, 300.dp), TableColumn(USER_HEADER, 170.dp), TableColumn(OFFSET_HEADER, 120.dp, end = true),
)

private val MQTT_COLUMNS = listOf(
    TableColumn(USER_HEADER, 170.dp), TableColumn(CLIENT_HEADER, 300.dp), TableColumn(PEER_HEADER, 170.dp), TableColumn(PROTOCOL_HEADER, 110.dp), TableColumn(TLS_HEADER, 70.dp),
)

@Composable
private fun PublishersTable(rows: List<StreamPublisherView>, sideways: ScrollState) {
    val columns = STREAM_PUBLISHER_COLUMNS
    Column(Modifier.fillMaxWidth().testTag("clientsStreamPublishers"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TableHeading(PUBLISHERS_HEADING, rows.size, "clientsStreamPublishersCount")
        TableBody(columns, sideways, scrollbarTag = "clientsStreamScrollbar") {
            rows.forEachIndexed { i, p ->
                TableRow("clientsStreamPublisherRow:$i", columns) {
                    Cell(p.reference, columns[0], "clientsStreamPublisherReference:$i")
                    Cell(p.connection, columns[1], "clientsStreamPublisherConnection:$i", mono = true, dim = p.settling)
                    Cell(p.user, columns[2], "clientsStreamPublisherUser:$i", dim = p.settling, label = if (p.userMissing) NO_USER_LABEL else null)
                    Cell(p.published, columns[3], "clientsStreamPublisherPublished:$i", dim = p.settling)
                }
            }
        }
    }
}

@Composable
private fun ConsumersTable(rows: List<StreamConsumerView>, sideways: ScrollState) {
    val columns = STREAM_CONSUMER_COLUMNS
    Column(Modifier.fillMaxWidth().testTag("clientsStreamConsumers"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TableHeading(CONSUMERS_HEADING, rows.size, "clientsStreamConsumersCount")
        TableBody(columns, sideways, scrollbarTag = "clientsStreamScrollbar") {
            rows.forEachIndexed { i, c ->
                TableRow("clientsStreamConsumerRow:$i", columns) {
                    Cell(c.name, columns[0], "clientsStreamConsumerName:$i")
                    Cell(c.connection, columns[1], "clientsStreamConsumerConnection:$i", mono = true, dim = c.settling)
                    Cell(c.user, columns[2], "clientsStreamConsumerUser:$i", dim = c.settling, label = if (c.userMissing) NO_USER_LABEL else null)
                    Cell(c.offset, columns[3], "clientsStreamConsumerOffset:$i", dim = c.settling)
                }
            }
        }
    }
}

/** The MQTT clients as a second view of connections already listed above (one connection is still one connection). */
@Composable
internal fun MqttSection(clients: List<MqttClientView>) {
    val sideways = rememberScrollState()
    Column(Modifier.fillMaxWidth().padding(top = 16.dp).testTag("clientsMqtt"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TableHeading(MQTT_HEADING, clients.size, "clientsMqttCount")
        TableBody(MQTT_COLUMNS, sideways, scrollbarTag = null) {
            clients.forEachIndexed { i, m ->
                TableRow("clientsMqttRow:$i", MQTT_COLUMNS) {
                    Cell(m.user, MQTT_COLUMNS[0], "clientsMqttUser:$i")
                    Cell(m.label, MQTT_COLUMNS[1], "clientsMqttLabel:$i", mono = true)
                    Cell(m.peer.orEmpty(), MQTT_COLUMNS[2], "clientsMqttPeer:$i", mono = true)
                    Cell(m.protocol, MQTT_COLUMNS[3], "clientsMqttProtocol:$i")
                    Box(Modifier.width(scaled(MQTT_COLUMNS[4].width)).padding(end = 8.dp).testTag("clientsMqttTls:$i")) { if (m.tls) Pill(TLS_HEADER) }
                }
            }
        }
    }
}

@Composable
private fun TableHeading(label: String, count: Int, countTag: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        Pill(ClientsTexts.grouped(count), Modifier.testTag(countTag))
    }
}

/** The pill of the mockup: a small rounded label (a count, or TLS). */
@Composable
private fun Pill(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = modifier.background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** The header and the rows move sideways as one; the header cells never wrap. A visible scrollbar sits under every table. */
@Composable
private fun TableBody(columns: List<TableColumn>, sideways: ScrollState, scrollbarTag: String?, rows: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.horizontalScroll(sideways)) {
            Row(Modifier.padding(vertical = 6.dp)) {
                columns.forEach { c ->
                    Text(
                        c.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        textAlign = if (c.end) TextAlign.End else TextAlign.Start,
                        modifier = Modifier.width(scaled(c.width)).padding(end = 8.dp),
                    )
                }
            }
            HorizontalDivider(Modifier.width(tableWidth(columns)))
            rows()
        }
        // Every table has a visible scrollbar for mouse users; [scrollbarTag] only names it for tests.
        HorizontalScrollbar(rememberScrollbarAdapter(sideways), Modifier.fillMaxWidth().let { if (scrollbarTag != null) it.testTag(scrollbarTag) else it })
    }
}

@Composable
private fun TableRow(tag: String, columns: List<TableColumn>, cells: @Composable () -> Unit) {
    Column {
        Row(Modifier.padding(vertical = 6.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) { cells() }
        // Inside the sideways scroll a plain divider has no width to fill, so it gets the width of the columns.
        HorizontalDivider(Modifier.width(tableWidth(columns)))
    }
}

/** One cell: exactly the text of the view. [dim] is the settling style ("unknown", "updating"); [label] is the accessible label of the em dash. */
@Composable
private fun Cell(text: String, column: TableColumn, tag: String, mono: Boolean = false, dim: Boolean = false, label: String? = null) {
    val base = Modifier.width(scaled(column.width)).padding(end = 8.dp).testTag(tag)
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        fontFamily = if (mono) FontFamily.Monospace else null,
        color = if (dim) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        textAlign = if (column.end) TextAlign.End else TextAlign.Start,
        modifier = if (label != null) base.semantics { contentDescription = label } else base,
    )
}

// Words of fixed fields drawn in docs/ux/Access.dc.html (frames cl-stream, cl-mqtt); they label columns and carry no state.
private const val LOADING_TEXT = "loading..."
private const val PUBLISHERS_HEADING = "Publishers"
private const val CONSUMERS_HEADING = "Consumers"
private const val MQTT_HEADING = "MQTT clients"
private const val REFERENCE_HEADER = "Reference"
private const val CONSUMER_HEADER = "Consumer"
private const val CONNECTION_HEADER = "Connection"
private const val USER_HEADER = "User"
private const val PUBLISHED_HEADER = "Published"
private const val OFFSET_HEADER = "Offset"
private const val CLIENT_HEADER = "Client"
private const val PEER_HEADER = "Peer"
private const val PROTOCOL_HEADER = "Protocol"
private const val TLS_HEADER = "TLS"

/** The accessible label of the em dash: the shared text of the stream screen. */
private const val NO_USER_LABEL = StreamClientsTexts.NO_USER_NAME
