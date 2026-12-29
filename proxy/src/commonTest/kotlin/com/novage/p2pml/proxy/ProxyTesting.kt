package com.novage.p2pml.proxy

import com.novage.p2pml.core.Core
import com.novage.p2pml.core.CoreConfig
import io.ktor.http.Url
import kotlin.io.encoding.Base64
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

/** An engine whose check of a connection says [isOwn]; with null, it has no check. */
internal fun testEngine(
    callerDispatcher: CoroutineDispatcher = @Suppress("InjectDispatcher") Dispatchers.Default,
    isOwn: Boolean? = true,
    core: CoreConfig = testConfig(),
) =
    ProxyP2PEngine(
        ProxyP2PEngineConfig(core),
        Core(core),
        isOwn?.let { PlayerCheck { _, _, _ -> it } },
        { callerDispatcher },
    )

/** The URL of [name], which is beside the playlist with this URL. */
internal fun String.sibling(name: String): String =
    "${substringBefore('?').substringBeforeLast('/')}/$name"

/** A new pathway of a steering manifest, made from [base]. */
internal fun clone(replacement: String, id: String = "C", base: String = "A") =
    """{"BASE-ID":"$base","ID":"$id","URI-REPLACEMENT":{$replacement}}"""

/** The manifest of a steering server that makes the pathways [clones]. */
internal fun manifest(vararg clones: String) =
    """{"VERSION":1,"PATHWAY-CLONES":[${clones.joinToString(",")}],"PATHWAY-PRIORITY":["C","A"]}"""

/** The user part of a local URL: the secret of its port. */
internal fun Url.credentials() = "$user:$password"

/** The header with which a player sends [credentials]. */
internal fun basic(credentials: String) =
    mapOf("Authorization" to "Basic ${Base64.encode(credentials.encodeToByteArray())}")

/** The header of the last request of a connection. */
internal val CLOSE = "Connection" to "close"
