package com.novage.p2pml.testing

/** The thread that calls this, to compare with another one. */
expect fun currentThread(): Any

/** Whether this is iOS or macOS, for the few rules that differ there. */
expect val isApple: Boolean
