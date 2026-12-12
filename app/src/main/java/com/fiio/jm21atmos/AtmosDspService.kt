package com.fiio.jm21atmos

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.EnvironmentalReverb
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
        var subBassDb = 7.5f
        var midBassDb = 3.5f
        var tubeWarmthDb = 2.0f
        var vocalDb = 3.5f
        var airTrebleDb = 5.0f
        var surroundStrength = 1000
    }

    private var dynamics: DynamicsProcessing? = null
    private var legacyEq: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var cinemaReverb: EnvironmentalReverb? = null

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
                    true, 10, // Pre-EQ
                    true, 3,  // 3-Band Cinema MBC
                    true, 10, // Post-EQ Cinema Spatial Curve
                    true      // Output Limiter
                ).build()
                dynamics = DynamicsProcessing(100, 0, cfg).apply { enabled = true }
            }

            // 1. Pre-EQ: User Tone & Bass/Treble Controls
            val freqs = floatArrayOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
            val preGains = floatArrayOf(
                subBassDb,
                subBassDb * 0.9f,
                midBassDb,
                tubeWarmthDb,
                -1.2f, // Scoop boxy mid-range for out-of-head theater depth
                -0.5f,
                vocalDb * 0.8f,
                vocalDb,
                airTrebleDb * 0.85f,
                airTrebleDb
            )
            for (i in freqs.indices) {
                dynamics?.setPreEqBandAllChannelsTo(i, DynamicsProcessing.EqBand(true, freqs[i], preGains[i]))
            }

            // 2. 3-Band Cinema Multi-Band Compressor (Sub Slam + Dialogue Focus + Surround Air)
            val mbcSub = DynamicsProcessing.MbcBand(
                true, 140f, 8f, 55f, 2.5f, -20f, 4f, -50f, 1.0f, 0f, 2.5f
            )
            val mbcMid = DynamicsProcessing.MbcBand(
                true, 2600f, 10f, 45f, 1.8f, -22f, 3f, -50f, 1.0f, 0f, 1.5f
            )
            val mbcHigh = DynamicsProcessing.MbcBand(
                true, 20000f, 5f, 35f, 1.6f, -24f, 3f, -50f, 1.0f, 0f, 2.2f
            )
            dynamics?.setMbcBandAllChannelsTo(0, mbcSub)
            dynamics?.setMbcBandAllChannelsTo(1, mbcMid)
            dynamics?.setMbcBandAllChannelsTo(2, mbcHigh)

            // 3. Post-EQ: Atmos Height & Theater HRTF Spatial Contour
            val postGains = floatArrayOf(1.5f, 1.0f, 0f, -0.8f, -1.0f, 0.5f, 1.5f, 2.2f, 2.8f, 3.2f)
            for (i in freqs.indices) {
                dynamics?.setPostEqBandAllChannelsTo(i, DynamicsProcessing.EqBand(true, freqs[i], postGains[i]))
            }

            val limiter = DynamicsProcessing.Limiter(true, true, 0, 1.5f, 45f, 6f, -0.3f, 0f)
            dynamics?.setLimiterAllChannelsTo(limiter)

            engineMode = "Cinema Atmos 3D + 3-Band MBC Active"
        } catch (e: Exception) {
            setupLegacyFallback()
        }

        // 4. Max Stereo Widener / Virtualizer
        try {
            if (virtualizer == null) {
                virtualizer = Virtualizer(100, 0).apply { enabled = true }
            }
            if (virtualizer?.strengthSupported == true) {
                virtualizer?.setStrength(surroundStrength.coerceIn(0, 1000).toShort())
            }
        } catch (_: Exception) {}

        // 5. Sub-Bass Theater Punch
        try {
            if (bassBoost == null) {
                bassBoost = BassBoost(100, 0).apply { enabled = true }
            }
            val boostVal = ((subBassDb / 10f) * 850f).toInt().coerceIn(0, 1000).toShort()
            if (bassBoost?.strengthSupported == true) {
                bassBoost?.setStrength(boostVal)
            }
        } catch (_: Exception) {}

        // 6. Subtle Cinema-Hall Early Reflections (Out-of-head theater stage)
        try {
            if (cinemaReverb == null) {
                cinemaReverb = EnvironmentalReverb(100, 0).apply {
                    roomLevel = (-1600 + (surroundStrength * 0.6)).toInt().coerceIn(-9000, 0).toShort()
                    roomHFLevel = (-400).toShort()
                    decayTime = 320 // Short 320ms theater early reflection (no bathroom echo)
                    decayHFRatio = 650.toShort()
                    reflectionsLevel = (-900 + (surroundStrength * 0.5)).toInt().coerceIn(-9000, 1000).toShort()
                    reflectionsDelay = 24
                    reverbLevel = (-1800).toShort()
                    reverbDelay = 38
                    diffusion = 750.toShort()
                    density = 800.toShort()
                    enabled = surroundStrength > 100
                }
            } else {
                cinemaReverb?.enabled = surroundStrength > 100
                cinemaReverb?.roomLevel = (-1600 + (surroundStrength * 0.6)).toInt().coerceIn(-9000, 0).toShort()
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
        try { cinemaReverb?.release() } catch (_: Exception) {}
        dynamics = null
        legacyEq = null
        bassBoost = null
        virtualizer = null
        cinemaReverb = null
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
            .setContentTitle("JM21 Atmos Cinema 3D Active")
            .setContentText("3-Band Cinema MBC + Theater Stage running system-wide")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }
}
