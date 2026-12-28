package com.companion.cc.ui.group

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Offline by default. After supervisor verification only: provision ~/.sylora-v3-cny3.journal ONCE
 * with CREATE_NEW, ASCII V3Budget.HEADER (LF, no BOM); never replace or reset a spent/lost journal.
 * Provision private directory ~/.sylora-v3-review for exclusive, local-only synthetic reply files.
 * Same machine, account and ledger for the campaign. Recheck standard V3 prices and sunset before
 * each stage. Set SYLORA_V3_LIVE=1, SYLORA_V3_STAGE=CONNECT|LUNCH|MIDNIGHT (one per run),
 * SYLORA_V3_REVIEWED=CNY3-V3-2-8, inject SYLORA_V3_API_KEY through the process environment.
 * Select only liveSyntheticRoundTrip. --offline controls Gradle dependencies, not OkHttp.
 *
 * This class is excluded from every default unit-test task by app/build.gradle.kts; run it with
 * `-PsyloraLiveProbe` so a merely-exported environment cannot spend money by accident.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class SiliconFlowV3LiveProbeTest {
    @Test fun liveSyntheticRoundTrip() {
        val probe = V3Probe.authorized(System.getenv("SYLORA_V3_LIVE"), System.getenv("SYLORA_V3_STAGE"),
            System.getenv("SYLORA_V3_REVIEWED"), System.getenv("SYLORA_V3_EXTENSION")) { System.getenv("SYLORA_V3_API_KEY") }
        assumeTrue("live V3 stage, review or dedicated credential absent", probe != null)
        probe!!.use {
            GroupPrivateRoundTripTest().syntheticProviderRoundTrip(it)
            assertTrue("stage incomplete", it.samples.size == it.stage.limit && it.samples.all { s -> s.valid && (s.saved || s.blocked) })
        }
    }
}
