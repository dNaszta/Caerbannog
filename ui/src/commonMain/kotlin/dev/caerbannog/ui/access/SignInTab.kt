package dev.caerbannog.ui.access

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.caerbannog.core.access.PluginLine
import dev.caerbannog.core.access.SecretGuard
import dev.caerbannog.core.access.SignInScreen
import dev.caerbannog.core.access.SignInState
import dev.caerbannog.core.access.VhostRowView
import dev.caerbannog.core.access.VhostsStatus
import dev.caerbannog.ui.components.CenteredMessage
import dev.caerbannog.ui.connections.AppIcon
import dev.caerbannog.ui.connections.ConnectionIcon
import dev.caerbannog.ui.connections.SmallIconSize

/**
 * The Sign-in tab (`docs/ux/Access.dc.html`, frames `sign-*`): it draws the strings of [state] and decides none, so what is shown is what `toDisplayText()` copies.
 * No control here changes anything: [SignInEvents] has no such method.
 *
 * Stable test tags: signInScreen, signInHonesty, signInStatement, signInTokenExplanation, signInUser, signInTags, signInTag:<tag>, signInResolvedLabel,
 * signInVhostsTable, signInVhostRow:<name>, signInVhostNote:<name>, signInVhostsEmpty, signInReadError, signInPermissionsNote, signInPluginLine,
 * signInPluginDetail, signInLoading, signInMessage, signInDetail, signInContent (dimmed while stale), signInRetry, plus the banner tags of the other tabs.
 */
@Composable
internal fun SignInPage(state: SignInState, events: SignInEvents, tab: AccessTab, onTab: (AccessTab) -> Unit) {
    when (val screen = state.screen) {
        SignInScreen.NotConnected, SignInScreen.Connecting -> CenteredMessage(text = state.message, tag = "signInMessage")
        SignInScreen.Locked -> MessageWithTabs(tab, onTab) {
            CenteredMessage(text = state.message, icon = AppIcon.Block, tag = "signInMessage") { state.detail?.let { Detail(it) } }
        }
        is SignInScreen.Failed -> MessageWithTabs(tab, onTab) {
            CenteredMessage(text = state.message ?: screen.reason, icon = AppIcon.Error, tag = "signInMessage") {
                state.detail?.let { Detail(it) }
                state.action?.let { label ->
                    Button(onClick = events::retry, modifier = Modifier.testTag("signInRetry").semantics { text = AnnotatedString(label) }) { Text(label) }
                }
            }
        }
        SignInScreen.Loading, SignInScreen.Loaded -> SignInBody(state, events, tab, onTab)
    }
}

@Composable
private fun Detail(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("signInDetail"))
}

@Composable
private fun SignInBody(state: SignInState, events: SignInEvents, tab: AccessTab, onTab: (AccessTab) -> Unit) {
    // The scroll sits on the page column, where the content overflows; the cards below size to their text.
    Column(
        Modifier.fillMaxSize().testTag("signInScreen").verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AccessBanners(state.connectionBanner, state.refusalBanner, state.readErrorBanner, state.notEncrypted, state.action, events::retry)
        TabRow(tab, onTab)
        Column(Modifier.testTag("signInContent").alpha(if (state.stale) 0.6f else 1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    state.honesty?.let { Note(AppIcon.Info, it, "signInHonesty") }
                    if (state.screen is SignInScreen.Loading) {
                        LoadingRows(state.message, "signInLoading")
                    } else {
                        SignInCards(state, events)
                    }
                }
            }
        }
    }
}

@Composable
private fun SignInCards(state: SignInState, events: SignInEvents) {
    state.statement?.let { statement ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Note(AppIcon.VerifiedUser, statement, "signInStatement", FontWeight.Medium)
                state.tokenExplanation?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("signInTokenExplanation")) }
            }
        }
    }
    state.user?.let { UserCard(state, it, events) }
    state.pluginText?.let { PluginCard(state, it) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UserCard(state: SignInState, user: String, events: SignInEvents) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(CONNECTION_USER_HEADING, style = MaterialTheme.typography.titleSmall)
            Field(USER_LABEL) { Text(user, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("signInUser")) }
            Field(TAGS_LABEL) {
                FlowRow(Modifier.testTag("signInTags"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.tags.forEach { tag -> SuggestionChip(onClick = {}, label = { Text(tag) }, modifier = Modifier.testTag("signInTag:$tag")) }
                    state.resolvedLabel?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("signInResolvedLabel")) }
                }
            }
            Field(VHOSTS_LABEL) { Vhosts(state, events) }
            state.permissionsNote?.let { Note(AppIcon.Info, it, "signInPermissionsNote") }
        }
    }
}

@Composable
private fun Field(label: String, value: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Label(label)
        Column(Modifier.weight(1f)) { value() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Vhosts(state: SignInState, events: SignInEvents) {
    when (state.vhostsStatus) {
        VhostsStatus.Listed -> FlowRow(Modifier.testTag("signInVhostsTable"), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            state.vhosts.forEachIndexed { index, row -> VhostEntry(row, index) }
        }
        VhostsStatus.Empty -> Text(state.vhostsMessage.orEmpty(), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("signInVhostsEmpty"))
        VhostsStatus.Unreadable -> Column(Modifier.testTag("signInReadError"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            state.vhostsMessage?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            state.vhostsReason?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            // The banners carry their own Retry; a list error alone has this one.
            if (state.connectionBanner == null && state.refusalBanner == null && state.readErrorBanner == null) {
                state.action?.let { TextButton(onClick = events::retry, modifier = Modifier.testTag("signInRetry")) { Text(it) } }
            }
        }
        VhostsStatus.Loading, VhostsStatus.None -> Unit
    }
}

@Composable
private fun VhostEntry(row: VhostRowView, index: Int) {
    // Names hidden by the guard all read the same, so they are told apart by position (as on the Who am I tab).
    val key = if (row.name == SecretGuard.HIDDEN) "${row.name}:$index" else row.name
    Row(Modifier.testTag("signInVhostRow:$key"), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(row.name, style = MaterialTheme.typography.bodyMedium)
        row.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("signInVhostNote:$key")) }
    }
}

@Composable
private fun PluginCard(state: SignInState, line: String) {
    // No icon says "used": the plugin line only says loaded or not, or that it could not be told (S-C).
    val icon = if (state.plugin is PluginLine.CannotTell) AppIcon.Help else AppIcon.Info
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Note(icon, line, "signInPluginLine", FontWeight.Medium)
            state.pluginDetail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("signInPluginDetail")) }
        }
    }
}

/** An icon and one text that wraps beside it (the `weight` keeps the text inside the row at a narrow width or a big font). */
@Composable
private fun Note(icon: AppIcon, text: String, tag: String, weight: FontWeight? = null) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        ConnectionIcon(icon, SmallIconSize, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = weight, modifier = Modifier.weight(1f).testTag(tag))
    }
}

// Words of fixed fields drawn in docs/ux/Access.dc.html (frames sign-*); they carry no state, like the labels of the Who am I tab.
private const val CONNECTION_USER_HEADING = "The connection user"
private const val VHOSTS_LABEL = "Virtual hosts"
