/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.asterismo.otternews.data.NewsRepository
import java.util.concurrent.TimeUnit

/** Mira los grupos y los canales cada 15 minutos, el mínimo que permite Android, y avisa de lo nuevo. */
class CheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        for (f in (applicationContext as OtterApp).repo.check()) show(applicationContext, f)
        // Si algo falló, la próxima revisión vuelve a probar: insistir antes gasta batería.
        return Result.success()
    }

    companion object {
        const val OPEN = "io.github.asterismo.otternews.ABRIR"
        const val SERVER = "servidor"
        const val GROUP = "grupo"
        const val MESSAGE = "mensaje"
        private const val WORK = "revisar"
        private const val CHANNEL = "mensajes"
        private const val ID = 1
        private const val LINES = 6

        fun schedule(context: Context, on: Boolean) {
            val manager = WorkManager.getInstance(context)
            if (!on) {
                manager.cancelUniqueWork(WORK)
                return
            }
            val request = PeriodicWorkRequestBuilder<CheckWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                // La primera no enseguida: al abrir la app ya se actualiza.
                .setInitialDelay(15, TimeUnit.MINUTES)
                .build()
            manager.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun allowed(context: Context): Boolean =
            NotificationManagerCompat.from(context).areNotificationsEnabled() &&
                (Build.VERSION.SDK_INT < 33 ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

        fun clear(context: Context) = NotificationManagerCompat.from(context).cancelAll()

        /** Un aviso por grupo. El permiso se mira en allowed(). */
        @SuppressLint("MissingPermission")
        fun show(context: Context, f: NewsRepository.Fresh) {
            if (!allowed(context)) return
            val manager = NotificationManagerCompat.from(context)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.notify_channel), NotificationManager.IMPORTANCE_DEFAULT),
            )
            val count = f.items.size
            val total = context.resources.getQuantityString(R.plurals.notify_new, count, count)
            val tag = "${f.group.serverId}/${f.group.name}"
            val open = Intent(context, MainActivity::class.java).setAction(OPEN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(SERVER, f.group.serverId).putExtra(GROUP, f.group.name)
                .putExtra(MESSAGE, if (count == 1) f.items.first().messageId else null)
            // Un pedido por grupo: si no, el de uno pisa al del otro.
            val tap = PendingIntent.getActivity(context, tag.hashCode(), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            fun base() = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification)
            val style = NotificationCompat.InboxStyle()
            for (o in f.items.take(LINES)) style.addLine("${o.author}: ${o.subject}")
            val n = base()
                .setContentTitle(f.group.title)
                .setContentText(if (count == 1) f.items.first().let { "${it.author}: ${it.subject}" } else total)
                .setSubText(f.server)
                .setNumber(count)
                .setStyle(style.setSummaryText(f.server))
                .setContentIntent(tap).setAutoCancel(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(base().setContentTitle(total).build())
            manager.notify(tag, ID, n.build())
        }
    }
}
