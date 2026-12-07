/*
 * NeuroAgent - Autonomous AI Agent for Android
 * Copyright (C) 2026 NeuroAgent contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package com.neuroagent.schedule

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.neuroagent.MainActivity
import com.neuroagent.NeuroAgentApp
import com.neuroagent.R
import com.neuroagent.data.TaskEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * Inexact alarms are used on purpose: exact ones need SCHEDULE_EXACT_ALARM on Android 12+,
 * an extra user-facing permission for a feature that mostly runs "within a few minutes".
 * `setAndAllowWhileIdle` still fires in Doze within a maintenance window.
 */
object AlarmScheduler {

    fun store(context: Context) = ScheduleStore(File(context.filesDir, "schedules"))

    fun schedule(context: Context, entry: ScheduleEntry) {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        runCatching {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, entry.atEpochMs, pending(context, entry.id))
        }
    }

    fun cancel(context: Context, id: Long) {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        manager.cancel(pending(context, id))
        pending(context, id).cancel()
    }

    fun rescheduleAll(context: Context) {
        val now = System.currentTimeMillis()
        store(context).prune(now).forEach { schedule(context, it) }
    }

    private fun pending(context: Context, id: Long): PendingIntent {
        val intent = Intent(context, ScheduleReceiver::class.java).putExtra(EXTRA_ID, id)
        return PendingIntent.getBroadcast(
            context,
            id.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    const val EXTRA_ID = "schedule_id"
}

/** Fires one scheduled prompt and reports the outcome in the notification shade. */
class ScheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(AlarmScheduler.EXTRA_ID, -1L)
        if (id < 0) return
        val app = context.applicationContext as? NeuroAgentApp ?: return
        val store = AlarmScheduler.store(context)
        val entry = store.byId(id) ?: return
        store.remove(id)

        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                if (entry.atEpochMs > System.currentTimeMillis() + 5_000) {
                    // The alarm fired early: save it again and re-arm under the new id.
                    val rearmed = store.add(entry.prompt, entry.atEpochMs)
                    if (rearmed != null) AlarmScheduler.schedule(context, rearmed)
                    return@launch
                }
                app.subagents.start(entry.prompt) { task -> notifyResult(context, task) }
            } finally {
                pending.finish()
            }
        }
    }

    private fun notifyResult(context: Context, task: TaskEntity) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Задачи по расписанию", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        val body = when (task.state) {
            "DONE" -> task.result.orEmpty().ifBlank { "Готово" }
            "FAILED" -> task.error ?: "Ошибка"
            "CANCELLED" -> "Отменено"
            else -> task.state
        }.take(500)
        val open = PendingIntent.getActivity(
            context,
            task.id.hashCode(),
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(context.getString(R.string.schedule_done, task.prompt.take(40)))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(task.id.toInt(), notification) }
    }

    private companion object { const val CHANNEL = "schedules" }
}

/** Re-arms pending schedules after a reboot; alarms do not survive it. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        AlarmScheduler.rescheduleAll(context.applicationContext)
    }
}
