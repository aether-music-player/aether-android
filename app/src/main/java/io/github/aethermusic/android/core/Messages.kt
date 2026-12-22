package io.github.aethermusic.android.core

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Short notices for the user, shown as a snackbar by whatever screen is up. */
class Messages {
    private val flow = MutableSharedFlow<String>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val messages = flow.asSharedFlow()
    fun show(text: String) {
        flow.tryEmit(text)
    }
}
