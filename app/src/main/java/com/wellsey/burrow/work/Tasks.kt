package com.wellsey.burrow.work

import android.content.Context
import com.wellsey.burrow.data.Progress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Long jobs (copying, moving, uploading, downloading...) run here rather than in a screen's
 * view model, so they carry on when Burrow is in the background or swiped away.
 * [TransferService] keeps the app alive and shows a notification while any lane is busy.
 */
object Tasks {
    // A failed job shouldn't take the whole app down with it
    val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate +
            kotlinx.coroutines.CoroutineExceptionHandler { _, e -> e.printStackTrace() },
    )

    /** Jobs on the phone's own storage. */
    val files = Lane()
    /** Jobs on network servers. */
    val network = Lane()

    val all = listOf(files, network)
    val busy get() = all.any { it.busy }
}

/** One job at a time, with its progress and messages shared by every screen that shows it. */
class Lane {
    val progress = MutableStateFlow<Progress?>(null)
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)

    private var job: Job? = null
    val busy get() = job?.isActive == true

    /** The last thing said, for the "finished" notification when Burrow isn't on screen. */
    @Volatile var lastMessage: String? = null
        private set

    fun message(text: String) {
        lastMessage = text
        messages.tryEmit(text)
    }

    fun launch(ctx: Context, title: String, block: suspend CoroutineScope.() -> Unit): Job {
        lastMessage = null
        progress.value = com.wellsey.burrow.data.Progress(title, 0, 0)
        val j = Tasks.scope.launch(block = block)
        job = j
        TransferService.start(ctx.applicationContext)
        return j
    }

    fun cancel() {
        job?.cancel()
        progress.value = null
    }
}
