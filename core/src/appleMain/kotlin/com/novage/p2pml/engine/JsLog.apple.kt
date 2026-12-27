package com.novage.p2pml.engine

import com.novage.p2pml.cinterop.p2pml_system_log
import kotlinx.cinterop.ExperimentalForeignApi

// A line of its own for each line of a stack: the system cuts a long one.
@OptIn(ExperimentalForeignApi::class)
internal actual val systemLog: JsLog = JsLog { level, message ->
    for (line in message.lineSequence()) p2pml_system_log(level.ordinal, line)
}
