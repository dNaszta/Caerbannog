package dev.caerbannog.ui.access

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.caerbannog.core.access.AccessScreen as Screen
import dev.caerbannog.core.access.AccessState
import dev.caerbannog.core.access.AccessTexts
import dev.caerbannog.core.access.ClientsScreen
import dev.caerbannog.core.access.ClientsState
import dev.caerbannog.core.access.ClientsTexts
import dev.caerbannog.core.access.MatchPreviewState
import dev.caerbannog.core.access.PermissionsState
import dev.caerbannog.core.access.PermissionsTexts
import dev.caerbannog.core.access.SecretGuard
import dev.caerbannog.core.access.SignInScreen
import dev.caerbannog.core.access.SignInState
import dev.caerbannog.core.access.SignInTexts
import dev.caerbannog.core.access.VhostRowView
import dev.caerbannog.core.access.VhostsStatus
import dev.caerbannog.core.connections.ConnectionControlEvents
import dev.caerbannog.core.connections.ConnectionControlState
import dev.caerbannog.core.streams.StreamClientsTexts
import dev.caerbannog.core.streams.UpdatedAge
import dev.caerbannog.ui.appframe.AppDestination
import dev.caerbannog.ui.appframe.AppFrame
import dev.caerbannog.ui.components.CenteredMessage
import dev.caerbannog.ui.components.LostConnectionBanner
import dev.caerbannog.ui.connections.AppIcon
import dev.caerbannog.ui.connections.ConnectionIcon
import dev.caerbannog.ui.connections.IconSize
import dev.caerbannog.ui.connections.SmallIconSize

/**
 * The read-only Access screen, Who am I tab (`docs/ux/Access.dc.html`, frames "Who am I: ..."), drawn inside the app frame. It draws the strings of
 * [state] and decides none. [nowMillis] is the clock for "Updated N s ago" and [updatedAtMillis] the time of the last good read. The screen reports
 * [AccessEvents.setShown] on entering and leaving the composition (D3). The Permissions tab (M10-03) is drawn by `PermissionsPage` and the Sign-in tab (M10-05) by `SignInPage`; the other tabs appear as their slices land.
 * No control here changes anything: [AccessEvents] has no such method.
 *
 * Stable test tags: accessScreen, accessTabWhoAmI, accessReadOnlyNote, accessMessage, accessLockedDetail, accessFailedDetail, accessRetry,
 * accessLoading, accessLoadingRow, accessContent (dimmed while stale), accessUser, accessTokenNote, accessTags, accessTag:<tag>, accessVhostsTable,
 * accessVhostRow:<name>, accessVhostNote:<name>, accessVhostsLoading, accessVhostsEmpty, accessVhostsError, accessVhostsReason, accessVhostsRetry,
 * accessConnectionBanner, accessRefusalBanner, accessNotEncrypted, updatedAge, refreshIcon. The Clients tab (M10-06) is drawn by `ClientsPage`.
 */
@Composable
fun AccessScreen(
    state: AccessState,
    updatedAtMillis: Long?,
    nowMillis: Long,
    events: AccessEvents,
    control: ConnectionControlState,
    controlEvents: ConnectionControlEvents,
    onNavigate: (AppDestination) -> Unit = {},
    permissions: PermissionsState = PermissionsState(),
    permissionsEvents: PermissionsEvents = NoPermissionsEvents,
    matchPreview: MatchPreviewState = MatchPreviewState(),
    matchPreviewEvents: MatchPreviewEvents = NoMatchPreviewEvents,
    signIn: SignInState = SignInState(),
    signInEvents: SignInEvents = NoSignInEvents,
    clients: ClientsState = ClientsState(),
    clientsEvents: ClientsEvents = NoClientsEvents,
    clientsQueues: List<ClientsQueueOption> = emptyList(),
) {
    val currentEvents by rememberUpdatedState(events)
    val currentPermissionsEvents by rememberUpdatedState(permissionsEvents)
    val currentSignInEvents by rememberUpdatedState(signInEvents)
    val currentClientsEvents by rememberUpdatedState(clientsEvents)
    var tab by remember { mutableStateOf(AccessTab.WhoAmI) }
    // Each view model reads only while its own tab is selected (D3): switching tabs or leaving the screen reports not shown to the tab that was open.
    DisposableEffect(tab) {
        val shown = when (tab) {
            AccessTab.WhoAmI -> currentEvents::setShown
            AccessTab.Permissions -> currentPermissionsEvents::setShown
            AccessTab.SignIn -> currentSignInEvents::setShown
            AccessTab.Clients -> currentClientsEvents::setShown
        }
        shown(true)
        onDispose { shown(false) }
    }
    AppFrame(
        title = AppDestination.Access.name,
        control = control,
        events = controlEvents,
        onNavigate = onNavigate,
        actions = { AccessActions(state, updatedAtMillis, nowMillis, events, permissions, permissionsEvents, signIn, signInEvents, clients, clientsEvents, tab) },
    ) {
        AccessBody(state, events, permissions, permissionsEvents, matchPreview, matchPreviewEvents, signIn, signInEvents, clients, clientsEvents, clientsQueues, nowMillis, tab) { tab = it }
    }
}

@Composable
private fun RowScope.AccessActions(
    state: AccessState,
    updatedAtMillis: Long?,
    nowMillis: Long,
    events: AccessEvents,
    permissions: PermissionsState,
    permissionsEvents: PermissionsEvents,
    signIn: SignInState,
    signInEvents: SignInEvents,
    clients: ClientsState,
    clientsEvents: ClientsEvents,
    tab: AccessTab,
) {
    UpdatedAge.text(nowMillis, updatedAtMillis)?.let { age ->
        Text(age, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("updatedAge"))
    }
    // Refresh is useful only while data is on screen and no banner offers its own Retry; a double press is harmless (D3).
    val canRefresh = when (tab) {
        AccessTab.WhoAmI -> state.screen is Screen.Loaded && state.connectionBanner == null && state.refusalBanner == null && state.readErrorBanner == null
        AccessTab.Permissions ->
            permissions.screen.hasData && permissions.connectionBanner == null && permissions.refusalBanner == null && permissions.readErrorBanner == null
        AccessTab.SignIn -> signIn.screen is SignInScreen.Loaded && signIn.connectionBanner == null && signIn.refusalBanner == null && signIn.readErrorBanner == null
        AccessTab.Clients -> clients.screen is ClientsScreen.Loaded && clients.connectionBanner == null && clients.refusalBanner == null && clients.readErrorBanner == null
    }
    IconButton(
        onClick = when (tab) {
            AccessTab.WhoAmI -> events::refreshNow
            AccessTab.Permissions -> permissionsEvents::refreshNow
            AccessTab.SignIn -> signInEvents::refreshNow
            AccessTab.Clients -> clientsEvents::refreshNow
        },
        enabled = canRefresh,
        modifier = Modifier.testTag("refreshIcon").semantics { contentDescription = StreamClientsTexts.REFRESH },
    ) {
        ConnectionIcon(AppIcon.Refresh, IconSize)
    }
}

/** The page of the selected tab: each tab draws its own state, so Permissions and Sign-in show their frames also when the Who am I read is locked or failed. */
@Composable
private fun AccessBody(
    state: AccessState,
    events: AccessEvents,
    permissions: PermissionsState,
    permissionsEvents: PermissionsEvents,
    matchPreview: MatchPreviewState,
    matchPreviewEvents: MatchPreviewEvents,
    signIn: SignInState,
    signInEvents: SignInEvents,
    clients: ClientsState,
    clientsEvents: ClientsEvents,
    clientsQueues: List<ClientsQueueOption>,
    nowMillis: Long,
    tab: AccessTab,
    onTab: (AccessTab) -> Unit,
) {
    when (tab) {
        AccessTab.Clients -> ClientsPage(clients, clientsEvents, clientsQueues, nowMillis, tab, onTab)
        AccessTab.Permissions -> PermissionsPage(permissions, permissionsEvents, tab, onTab, matchPreview, matchPreviewEvents)
        AccessTab.SignIn -> SignInPage(signIn, signInEvents, tab, onTab)
        AccessTab.WhoAmI -> WhoAmIPage(state, events, tab, onTab)
    }
}

@Composable
private fun WhoAmIPage(state: AccessState, events: AccessEvents, tab: AccessTab, onTab: (AccessTab) -> Unit) {
    when (val screen = state.screen) {
        Screen.NotConnected, Screen.Connecting -> Message(state.message)
        // The tab row stays when the Who am I read is locked or failed, so the other tabs can be reached (mockup, "Who am I: locked").
        Screen.Locked -> MessageWithTabs(tab, onTab) {
            Message(state.message, AppIcon.Block) {
                state.detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("accessLockedDetail")) }
            }
        }
        is Screen.Failed -> MessageWithTabs(tab, onTab) {
            Message(state.message ?: screen.reason, AppIcon.Error) {
                state.detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("accessFailedDetail")) }
                state.action?.let { RetryButton(it, events, "accessRetry") }
            }
        }
        Screen.Loading, Screen.Loaded -> WhoAmIBody(state, events, tab, onTab)
    }
}

/** A message frame that keeps the tab row (shared by Who am I and Sign-in). */
@Composable
internal fun MessageWithTabs(tab: AccessTab, onTab: (AccessTab) -> Unit, message: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 24.dp).padding(top = 16.dp)) { TabRow(tab, onTab) }
        message()
    }
}

@Composable
private fun Message(text: String?, icon: AppIcon? = null, action: (@Composable () -> Unit)? = null) {
    CenteredMessage(text = text, icon = icon, tag = "accessMessage", action = action)
}

@Composable
private fun RetryButton(label: String, events: AccessEvents, tag: String) {
    Button(onClick = events::retry, modifier = Modifier.testTag(tag).semantics { text = AnnotatedString(label) }) { Text(label) }
}

@Composable
private fun WhoAmIBody(state: AccessState, events: AccessEvents, tab: AccessTab, onTab: (AccessTab) -> Unit) {
    Column(
        Modifier.fillMaxSize().testTag("accessScreen").verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AccessBanners(state.connectionBanner, state.refusalBanner, state.readErrorBanner, state.notEncrypted, state.action, events::retry)
        TabRow(tab, onTab)
        state.readOnlyNote?.let { ReadOnlyNote(it) }
        val dim = if (state.stale) 0.6f else 1f
        Column(Modifier.testTag("accessContent").alpha(dim), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (state.screen is Screen.Loading) LoadingRows(state.message) else WhoAmIContent(state, events)
        }
    }
}

/** The banners both tabs share (D2, M10-02b): one place, so the two tabs say the same things in the same words. */
@Composable
internal fun AccessBanners(connection: String?, refusal: String?, readError: String?, notEncrypted: String?, action: String?, onRetry: () -> Unit) {
    connection?.let { LostConnectionBanner("$it. ${AccessTexts.CONNECTION_LOST_DETAIL}", action ?: AccessTexts.RETRY, onRetry, tag = "accessConnectionBanner") }
    refusal?.let { LostConnectionBanner("$it ${AccessTexts.CONNECTION_LOST_DETAIL}", action ?: AccessTexts.RETRY, onRetry, tag = "accessRefusalBanner") }
    readError?.let { LostConnectionBanner("$it ${AccessTexts.CONNECTION_LOST_DETAIL}", action ?: AccessTexts.RETRY, onRetry, tag = "accessReadErrorBanner") }
    notEncrypted?.let { NotEncryptedBanner(it) }
}

internal enum class AccessTab { WhoAmI, Permissions, SignIn, Clients }

@Composable
internal fun TabRow(tab: AccessTab, onTab: (AccessTab) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        TabLabel(WHO_AM_I_TAB, "accessTabWhoAmI", tab == AccessTab.WhoAmI) { onTab(AccessTab.WhoAmI) }
        TabLabel(PermissionsTexts.TAB, "accessTabPermissions", tab == AccessTab.Permissions) { onTab(AccessTab.Permissions) }
        TabLabel(SignInTexts.TAB, "accessTabSignIn", tab == AccessTab.SignIn) { onTab(AccessTab.SignIn) }
        TabLabel(ClientsTexts.TAB, "accessTabClients", tab == AccessTab.Clients) { onTab(AccessTab.Clients) }
    }
    HorizontalDivider()
}

@Composable
private fun TabLabel(label: String, tag: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.titleSmall,
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        modifier = Modifier.testTag(tag).clickable(role = Role.Tab, onClick = onClick).padding(vertical = 8.dp),
    )
}

@Composable
private fun NotEncryptedBanner(text: String) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp).testTag("accessNotEncrypted").semantics { this.text = AnnotatedString("$text. ${AccessTexts.NOT_ENCRYPTED_DETAIL}") },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ConnectionIcon(AppIcon.LockOpen, SmallIconSize, tint = MaterialTheme.colorScheme.onErrorContainer)
            Text("$text.", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
            Text(AccessTexts.NOT_ENCRYPTED_DETAIL, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
        }
    }
}

@Composable
internal fun ReadOnlyNote(text: String) {
    Row(Modifier.testTag("accessReadOnlyNote"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ConnectionIcon(AppIcon.Visibility, SmallIconSize, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun LoadingRows(message: String?, tag: String = "accessLoading") {
    Column(Modifier.testTag(tag), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("${tag}Row")) }
        repeat(2) { Text("loading...", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("${tag}Row")) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WhoAmIContent(state: AccessState, events: AccessEvents) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Label(USER_LABEL)
            Text(state.user.orEmpty(), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("accessUser"))
            if (state.tokenUser) {
                Text(AccessTexts.TOKEN_USER_NOTE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("accessTokenNote"))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Label(TAGS_LABEL)
            FlowRow(Modifier.testTag("accessTags"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                state.tags.forEach { tag -> SuggestionChip(onClick = {}, label = { Text(tag) }, modifier = Modifier.testTag("accessTag:$tag")) }
            }
        }
    }
    Text(VHOSTS_HEADING, style = MaterialTheme.typography.titleSmall)
    when (state.vhostsStatus) {
        VhostsStatus.Listed -> VhostTable(state.vhosts)
        VhostsStatus.Empty -> Text(state.vhostsMessage ?: AccessTexts.NO_VHOSTS, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("accessVhostsEmpty"))
        VhostsStatus.Unreadable -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(state.vhostsMessage ?: AccessTexts.VHOSTS_ERROR, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("accessVhostsError"))
            state.vhostsReason?.let { Text(AccessTexts.brokerText(it), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("accessVhostsReason")) }
            // The banners carry their own Retry; a list error alone has this one.
            if (state.connectionBanner == null && state.refusalBanner == null && state.readErrorBanner == null) {
                state.action?.let { TextButton(onClick = events::retry, modifier = Modifier.testTag("accessVhostsRetry")) { Text(it) } }
            }
        }
        VhostsStatus.Loading, VhostsStatus.None -> Text("loading...", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("accessVhostsLoading"))
    }
}

@Composable
internal fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(LABEL_WIDTH))
}

@Composable
private fun VhostTable(rows: List<VhostRowView>) {
    Column(Modifier.fillMaxWidth().testTag("accessVhostsTable")) {
        Row(Modifier.padding(vertical = 8.dp)) {
            Text(VHOST_COLUMN, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            Text(NOTE_COLUMN, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
        }
        HorizontalDivider()
        rows.forEachIndexed { index, row ->
            // Names hidden by the guard all read the same, so they are told apart by position (M10-02b).
            val key = if (row.name == SecretGuard.HIDDEN) "${row.name}:$index" else row.name
            Row(Modifier.padding(vertical = 8.dp).testTag("accessVhostRow:$key")) {
                Text(row.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text(row.note.orEmpty(), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).testTag("accessVhostNote:$key"))
            }
            HorizontalDivider()
        }
    }
}

// Column and heading words of the Who am I tab, drawn in docs/ux/Access.dc.html; they label fixed fields and carry no state.
private const val WHO_AM_I_TAB = "Who am I"
internal const val USER_LABEL = "User"
internal const val TAGS_LABEL = "Management tags"
private const val VHOSTS_HEADING = "Virtual hosts the broker lists for this user"
private const val VHOST_COLUMN = "Virtual host"
private const val NOTE_COLUMN = "Note"
private val LABEL_WIDTH = 160.dp
