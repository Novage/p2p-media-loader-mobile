package com.novage.p2pml.testing

import platform.Foundation.NSThread

actual fun currentThread(): Any = NSThread.currentThread

actual val isApple = true
