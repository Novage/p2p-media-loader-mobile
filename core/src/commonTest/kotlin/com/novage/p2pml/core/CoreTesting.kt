package com.novage.p2pml.core

import com.novage.p2pml.engine.JsEngine

/** The swarm ID of [testConfig]. */
internal const val SWARM_ID = "a\"b"

/**
 * No prefetch: the core loads only the segments that the tests ask for. No tracker: the tests need
 * no network.
 */
internal fun testConfig() =
    CoreConfig().apply {
        httpDownloadTimeWindow = 0.0
        p2pDownloadTimeWindow = 0.0
        announceTrackers = emptyList()
        swarmId = SWARM_ID
    }

/**
 * A line for each abort that reaches the JS core. Its onSegmentAbort does not show one: the core
 * can go on with a download that the player no longer waits for.
 */
internal fun JsEngine.logTheAborts() {
    post {
        evaluateScript(
            "import('p2p-media-loader-core').then(({ Core }) => {" +
                " const abort = Core.prototype.abortSegmentLoading;" +
                " Core.prototype.abortSegmentLoading = function (...args) {" +
                " console.log('abort ' + args[0]); return abort.apply(this, args); }; })",
            "patch.js",
        )
    }
}
