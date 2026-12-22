package com.kbhatiya999.jarvis

import com.kbhatiya999.jarvis.core.JarvisLog

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.kbhatiya999.jarvis.core.Watchable
import kotlinx.coroutines.runBlocking
import java.util.concurrent.TimeUnit

/** Checks the relay every 15 minutes, so messages arrive even when Jarvis isn't open. */
class RelayPollWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        if (runBlocking(kotlinx.coroutines.Dispatchers.Main) { AndroidPlatform.paymentOn(applicationContext) }) {
            return Result.success() // 115/1.1 Payment mode: skip quarter-hour tick
        }
        val jarvis = runBlocking(kotlinx.coroutines.Dispatchers.Main) { AndroidPlatform.jarvis(applicationContext) }
        // The same quarter-hour tick sends the phone's queued memory writes (raw words said while offline, outcomes, sensed state).
        runBlocking(kotlinx.coroutines.Dispatchers.Main) {
            try { jarvis.memory.flushQueue() } catch (e: Exception) { JarvisLog.w("Background", "queue flush failed", e) }
            // And keeps what Jarvis knows fresh, so a plan Gemini changed is seen within the half hour.
            try { jarvis.memory.refreshIfStale() } catch (e: Exception) { JarvisLog.w("Background", "working set refresh failed", e) }
        }
        // 86/1.3: everything upcoming is read again and its alarms set, so a plan changed elsewhere is not missed.
        runBlocking(kotlinx.coroutines.Dispatchers.Main) { CalendarAlarms.refresh(applicationContext) }
        // 86/0.2: the free database is paused when nothing writes to it; once a day something does.
        runBlocking(kotlinx.coroutines.Dispatchers.Main) {
            try { jarvis.memory.heartbeat() } catch (e: Exception) { JarvisLog.w("Background", "heartbeat failed", e) }
        }
        // A model that rested after a failure is tested again once its rest is over.
        runBlocking(kotlinx.coroutines.Dispatchers.Main) {
            try { jarvis.memory.retestResting() } catch (e: Exception) { JarvisLog.w("Background", "model retest failed", e) }
        }
        return if (runBlocking { jarvis.relay.poll() }) Result.success() else Result.retry()
    }

    companion object {
        fun schedule(context: Context) {
            val work = PeriodicWorkRequestBuilder<RelayPollWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("relay-poll", ExistingPeriodicWorkPolicy.KEEP, work)
        }
    }
}

/**
 * The nightly model test: once a day, on Wi-Fi while charging, every key's allowed models are tested (a tool call and its answer each), so the ranking is current
 * in the morning. About two small calls per model.
 */
class ModelTestWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val jarvis = runBlocking(kotlinx.coroutines.Dispatchers.Main) { AndroidPlatform.jarvis(applicationContext) }
        runBlocking(kotlinx.coroutines.Dispatchers.Main) {
            try { jarvis.memory.testAllKeys(background = true) } catch (e: Exception) { JarvisLog.w("Background", "nightly model test failed", e) }
        }
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val work = PeriodicWorkRequestBuilder<ModelTestWorker>(24, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresCharging(true).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("model-test", ExistingPeriodicWorkPolicy.KEEP, work)
        }
    }
}

/** Reads a shared [Watchable] as Compose state. */
@Composable
fun <T> Watchable<T>.observe(): T {
    var v by remember(this) { mutableStateOf(value) }
    DisposableEffect(this) {
        val s = watch { v = it }
        onDispose { s.cancel() }
    }
    return v
}
