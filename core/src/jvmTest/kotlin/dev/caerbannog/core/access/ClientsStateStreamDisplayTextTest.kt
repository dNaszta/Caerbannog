package dev.caerbannog.core.access

import dev.caerbannog.core.streams.StreamClientsTexts
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * M10-07 part A step 2 (test developer): `toDisplayText()` holds every new text and row of the stream target and of the MQTT section (what is drawn is what is copied, and what the "appears nowhere"
 * checks scan). Red until step 3 puts them into `toDisplayText()`. The reflection guard of [ClientsStateDisplayTextTest] (no String property left out) stays as it is: the new properties are no Strings.
 */
class ClientsStateStreamDisplayTextTest {
    private val loaded = ClientsState(screen = ClientsScreen.Loaded, message = null)

    @Test
    fun `every field of a stream row is in the display text, the settling and the no-user texts too`() {
        val state = loaded.copy(
            mode = ClientsMode.Queue,
            stream = StreamTargetView(
                "v-host", "s-name",
                StreamClientsView.Rows(
                    publishers = listOf(
                        StreamPublisherView("pref-x", "pconn-x", "puser-x", "1,234", settling = false, userMissing = false),
                        StreamPublisherView(StreamClientsTexts.UNNAMED, StreamClientsTexts.UNKNOWN, StreamClientsTexts.UPDATING, StreamClientsTexts.UPDATING, settling = true, userMissing = false),
                    ),
                    consumers = listOf(
                        StreamConsumerView("cname-x", "cconn-x", "cuser-x", "42", settling = false, userMissing = false),
                        StreamConsumerView("nouser-x", "nconn-x", StreamClientsTexts.NO_USER, "7", settling = false, userMissing = true),
                    ),
                ),
            ),
        )
        val shown = state.toDisplayText()
        for (text in listOf("v-host", "s-name", "pref-x", "pconn-x", "puser-x", "1,234", StreamClientsTexts.UNKNOWN, StreamClientsTexts.UPDATING, "cname-x", "cconn-x", "cuser-x", "42", "nouser-x", StreamClientsTexts.NO_USER)) {
            assertTrue(shown.contains(text), "\"$text\" is not in the display text:\n$shown")
        }
    }

    @Test
    fun `the plugin sentence and the loading state of a stream are in the display text`() {
        val missing = loaded.copy(mode = ClientsMode.Queue, stream = StreamTargetView("/", "s", StreamClientsView.PluginMissing(StreamClientsTexts.PLUGIN_MISSING)))
        assertTrue(missing.toDisplayText().contains(StreamClientsTexts.PLUGIN_MISSING))
        val loading = loaded.copy(mode = ClientsMode.Queue, stream = StreamTargetView("/", "loading-stream-x", StreamClientsView.Loading))
        assertTrue(loading.toDisplayText().contains("loading-stream-x"))
        val gone = loaded.copy(mode = ClientsMode.Queue, stream = StreamTargetView("/", "gone-stream-x", StreamClientsView.Gone(StreamClientsTexts.STREAM_GONE)))
        assertTrue(gone.toDisplayText().contains(StreamClientsTexts.STREAM_GONE), "the gone sentence is in the display text: ${gone.toDisplayText()}")
    }

    @Test
    fun `every field of an MQTT client is in the display text`() {
        val state = loaded.copy(mqtt = listOf(MqttClientView(user = "muser-x", label = "mlabel-x", peer = "mpeer-x", protocol = "MQTT 5-0", tls = true)))
        val shown = state.toDisplayText()
        for (text in listOf("muser-x", "mlabel-x", "mpeer-x", "MQTT 5-0")) assertTrue(shown.contains(text), "\"$text\" is not in the display text:\n$shown")
    }
}
