package com.novage.p2pml.proxy

import com.novage.p2pml.core.Core
import com.novage.p2pml.core.CoreConfig
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/** No prefetch, and no tracker: the core loads only what the player asks for. */
internal fun testConfig() =
    CoreConfig().apply {
        httpDownloadTimeWindow = 0.0
        p2pDownloadTimeWindow = 0.0
        announceTrackers = emptyList()
        swarmId = "proxy-test"
    }

/** A check that knows each connection while [isOwn] says so. */
internal class TestCheck(private val isOwn: () -> Boolean = { true }) : PlayerCheck {
    override fun isOwnConnection(serverPort: Int, clientAddress: ByteArray, clientPort: Int) =
        isOwn()
}

/** An engine whose check of a connection says [isOwn]; with null, it has no check. */
internal fun testEngine(
    callerDispatcher: CoroutineDispatcher = @Suppress("InjectDispatcher") Dispatchers.Default,
    isOwn: Boolean? = true,
    core: CoreConfig = testConfig(),
) =
    ProxyP2PEngine(
        ProxyP2PEngineConfig(core),
        Core(core),
        isOwn?.let { TestCheck { it } },
        { callerDispatcher },
    )

/** The URL of [name], which is beside the playlist with this URL. */
internal fun String.sibling(name: String): String =
    "${substringBefore('?').substringBeforeLast('/')}/$name"
