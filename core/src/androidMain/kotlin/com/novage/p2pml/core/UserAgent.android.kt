package com.novage.p2pml.core

import android.os.Build

internal actual fun systemName(): String = "Android ${Build.VERSION.RELEASE}"
