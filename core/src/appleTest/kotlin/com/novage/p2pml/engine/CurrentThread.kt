package com.novage.p2pml.engine

import platform.Foundation.NSThread

internal actual fun currentThread(): Any = NSThread.currentThread
