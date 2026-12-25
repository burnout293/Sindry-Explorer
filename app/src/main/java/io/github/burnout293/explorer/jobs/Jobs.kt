package io.github.burnout293.explorer.jobs

import android.content.Context
import android.util.Log
import io.github.burnout293.explorer.files.Progress
import io.github.burnout293.explorer.files.Report
import io.github.burnout293.explorer.files.Trouble
import io.github.burnout293.explorer.files.trouble
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Something long: a copy, a deletion, an extraction. */
class Job(val id: Int, val title: String) {
    private val _progress = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = _progress.asStateFlow()

    @Volatile var cancelled = false
        private set
    private var shown = 0L

    /** Null while it runs. */
    @Volatile var outcome: Outcome? = null

    fun cancel() {
        cancelled = true
    }

    /** At most ten times a second: the screen cannot follow each block. */
    fun show(progress: Progress) {
        val now = System.nanoTime()
        if (now - shown < 100_000_000 && progress.filesDone != progress.files && progress.checking == _progress.value.checking) return
        shown = now
        _progress.value = progress
    }
}

sealed interface Outcome {
    data class Done(val report: Report) : Outcome
    data class Failed(val trouble: Trouble) : Outcome
    data object Cancelled : Outcome
}

/** Runs jobs outside the screens, so that they go on when the app is left. */
class Jobs(private val context: Context, private val scope: CoroutineScope) {
    private val ids = AtomicInteger()
    private val lanes = Semaphore(2)
    private val _running = MutableStateFlow<List<Job>>(emptyList())
    val running: StateFlow<List<Job>> = _running.asStateFlow()

    /** Grows each time a job ends: open folders read themselves again. */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    fun changed() = _version.update { it + 1 }

    /** [then] is called on the main thread. */
    fun start(title: String, then: (Outcome) -> Unit = {}, work: (Job) -> Report): Job {
        val job = Job(ids.incrementAndGet(), title)
        _running.update { it + job }
        JobService.start(context)
        scope.launch(Dispatchers.Main) {
            val outcome = lanes.withPermit {
                withContext(Dispatchers.IO) {
                    try {
                        Outcome.Done(work(job))
                    } catch (_: CancellationException) {
                        Outcome.Cancelled
                    } catch (e: Exception) {
                        Log.w("Jobs", title, e)
                        Outcome.Failed(e.trouble())
                    }
                }
            }
            job.outcome = outcome
            _running.update { it - job }
            changed()
            then(outcome)
        }
        return job
    }
}
