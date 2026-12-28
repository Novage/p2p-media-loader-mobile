package com.novage.p2pml.proxy

/** On an iPhone, a process of the system opens AVPlayer's connections. On macOS, the app does. */
internal actual fun newPlayerCheck(): PlayerCheck? = SecretCheck()
