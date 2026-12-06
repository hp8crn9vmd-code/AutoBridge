package com.autobridge.app.dex

/**
 * A call to the delegated service waits on one thread behind the others. When its timeout passes before it even
 * started, the thread is busy with another call: keep waiting while that call has run less than [hungMs] (a slow task
 * poll, not a hung framework call). Only a call that is itself stuck, or queued behind a hung one, stops the desktop.
 */
internal object QueueWait {
    fun keepWaiting(runningSince: Long, now: Long, hungMs: Long): Boolean = runningSince > 0L && now - runningSince < hungMs
}
