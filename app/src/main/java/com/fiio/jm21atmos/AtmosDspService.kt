package com.fiio.jm21atmos

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.Virtualizer
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

class AtmosDspService : Service() {

    companion object {
        const val CHANNEL_ID = "jm21_atmos_dsp_channel"
        const val NOTIF_ID = 2101
        const val ACTION_UPDATE = "com.fiio.jm21atmos.UPDATE"
        const val ACTION_STOP = "com.fiio.jm21atmos.STOP"

        var isRunning = false
        var engineMode = "Inactive"
        var subBassDb = 5.5f
        var midBassDb = 3.0f
        var tubeWarmthDb = 2.5f
        var vocalDb = 2.0f
        var airTrebleDb = 3.5f
        var surroundStrength = 750
    }

    private var dynamics: DynamicsProcessing? = null
    private var legacyEq: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            releaseDsp()
            isRunning = false
            engineMode = "Stopped"
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        startForeground(NOTIF_ID, buildNotification())
        isRunning = true
        applyGlobalDsp()
        return START_STICKY
    }

    private fun applyGlobalDsp() {
        try {
            if (dynamics == null) {
                val cfg = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                    2,
                    true, 10,
                    true, 3,
                    false, 0,
                    true
                ).build()
                dynamics = DynamicsProcessing(100, 0, cfg).apply { enabled = true }
            }

            val freqs = floatArrayOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
            val gains = floatArrayOf(
                subBassDb,
                subBassDb * 0.85f,
                midBassDb,
                tubeWarmthDb,
                0.5f,
                0.0f,
                vocalDb * 0.7f,
                vocalDb,
                airTrebleDb * 0.8f,
                airTrebleDb
            )

            for (i in freqs.indices) {
                val band = DynamicsProcessing.EqBand(true, freqs[i], gains[i])
                dynamics?.setPreEqBandAllChannelsTo(i, band)
            }

            val mbcLow = DynamicsProcessing.MbcBand(
                true, 220f, 12f, 45f, 2.2f, -18f, 4f,
                -45f, 1.0f, 0f, tubeWarmthDb * 0.8f
            )
            dynamics?.setMbcBandAllChannelsTo(0, mbcLow)

            val limiter = DynamicsProcessing.Limiter(true, true, 0, 2f, 50f, 6f, -0.5f, 0f)
            dynamics?.setLimiterAllChannelsTo(limiter)

            engineMode = "Global Session 0 (DynamicsProcessing Active)"
        } catch (e: Exception) {
            setupLegacyFallback()
        }

        try {
            if (virtualizer == null) {
                virtualizer = Virtualizer(100, 0).apply { enabled = true }
            }
            if (virtualizer?.strengthSupported == true) {
                virtualizer?.setStrength(surroundStrength.coerceIn(0, 1000).toShort())
            }
        } catch (_: Exception) {}

        try {
            if (bassBoost == null) {
                bassBoost = BassBoost(100, 0).apply { enabled = true }
            }
            val boostVal = ((subBassDb / 10f) * 700f).toInt().coerceIn(0, 1000).toShort()
            if (bassBoost?.strengthSupported == true) {
                bassBoost?.setStrength(boostVal)
            }
        } catch (_: Exception) {}
    }

    private fun setupLegacyFallback() {
        try {
            if (legacyEq == null) {
                legacyEq = Equalizer(100, 0).apply { enabled = true }
            }
            val eq = legacyEq ?: return
            val bands = eq.numberOfBands.toInt()
            val minLv = eq.bandLevelRange[0]
            val maxLv = eq.bandLevelRange[1]
            for (b in 0 until bands) {
                val gainDb = when (b) {
                    0 -> subBassDb
                    1 -> midBassDb
                    2 -> tubeWarmthDb * 0.5f
                    3 -> vocalDb
                    else -> airTrebleDb
                }
                val millibels = (gainDb * 100f).toInt().coerceIn(minLv.toInt(), maxLv.toInt()).toShort()
                eq.setBandLevel(b.toShort(), millibels)
            }
            engineMode = "Global Session 0 (5-Band EQ + Virtualizer Active)"
        } catch (e: Exception) {
            engineMode = "Error: ${e.message}"
        }
    }

    private fun releaseDsp() {
        try { dynamics?.release() } catch (_: Exception) {}
        try { legacyEq?.release() } catch (_: Exception) {}
        try { bassBoost?.release() } catch (_: Exception) {}
        try { virtualizer?.release() } catch (_: Exception) {}
        dynamics = null
        legacyEq = null
        bassBoost = null
        virtualizer = null
    }

    override fun onDestroy() {
        releaseDsp()
        isRunning = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "JM21 Atmos Global DSP",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("JM21 Atmos Pro Active")
            .setContentText("System-wide Surround & Tube EQ running on all players")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }
}
