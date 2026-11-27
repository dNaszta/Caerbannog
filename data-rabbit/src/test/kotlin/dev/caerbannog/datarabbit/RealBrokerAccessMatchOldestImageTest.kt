package dev.caerbannog.datarabbit

import dev.caerbannog.core.access.fixtures.BrokerAnswer
import org.junit.jupiter.api.Tag
import org.testcontainers.junit.jupiter.Testcontainers

/**
 * M10-04d: the whole differential table of `RealBrokerAccessMatchTest` on the oldest 4.x image the repo pins (`BrokerImages.UPGRADE_4_0`), to see whether the
 * broker's pattern reading (Erlang `re` and PCRE of that image) differs from the pinned current image. Same rows, same checks, answers in `build/m10-04d-4_0-live-answers.tsv`.
 */
@Tag("broker")
@Testcontainers(disabledWithoutDocker = true)
class RealBrokerAccessMatchOldestImageTest : RealBrokerAccessMatchTest() {
    override val image: String = BrokerImages.UPGRADE_4_0
    override val tag: String = "m10-04d-4_0"

    /**
     * Measured on 4.0.9 (Erlang 27.3.4.20, PCRE 8.45) against 4.4.1 (Erlang 29.1.2, PCRE 10.47), 2026-11-27: PCRE 8.45 folds the Latin-1 case pair of `Á` against the
     * bytes of `あ` (NEW-065 allowed, 4.4.1 refuses), and stores a 5002-character pattern that 4.4.1 refuses as 400 `invalid_regexp` (NEW-118). The matcher says
     * "could not be read" for both (a measured `(?i)` divergence and the 256-character limit), so neither difference makes the matcher wrong.
     */
    override val brokerAnswerOfRow: Map<String, BrokerAnswer> = mapOf("NEW-065" to BrokerAnswer.Allowed, "NEW-118" to BrokerAnswer.Allowed)
}
