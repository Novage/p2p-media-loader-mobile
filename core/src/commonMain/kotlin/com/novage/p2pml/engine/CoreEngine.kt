package com.novage.p2pml.engine

import com.novage.p2pml.core.libraryUserAgent
import com.novage.p2pml.player.CoreSession

/** The JS engine that runs a core, as [com.novage.p2pml.core.Core] uses it (specs/engine.md). */
internal interface CoreEngine : AutoCloseable {
    /** The player bridge: the core of this engine's player. */
    val player: CoreSession

    /** Writes a warning to the engine's log. Any thread. */
    fun warn(message: String)

    /** Ends the engine, without waiting. Any thread, also the engine's. */
    override fun close()
}

/** The engine of a core, or null without the native code: the core then loads nothing. */
internal fun newCoreEngine(): CoreEngine? = nativeOrNull { JsEngine(libraryUserAgent()) }

/** What [create] gives, or null without the library's native code (on 32-bit x86). */
internal expect fun <T : Any> nativeOrNull(create: () -> T): T?
