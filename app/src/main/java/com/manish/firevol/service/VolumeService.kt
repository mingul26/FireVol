package com.manish.firevol.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.media.AudioManager
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.manish.firevol.R
import com.manish.firevol.ui.MainActivity
import com.manish.firevol.util.VolumePrefs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow
class VolumeService : Service() {

    companion object {
        const val CHANNEL_ID = "firevol_channel"
        const val NOTIF_ID   = 1
        private const val TAG = "FireVol"

        private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val EXTRA_STREAM_TYPE     = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        private const val EXTRA_NEW_VOL         = "android.media.EXTRA_VOLUME_STREAM_VALUE"
        private const val EXTRA_PREV_VOL        = "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE"
        private const val PERCEPTUAL_CURVE_POWER = 1.8f
    }

    private lateinit var prefs: VolumePrefs
    private lateinit var am: AudioManager
    private lateinit var wm: WindowManager

    private val handler = Handler(Looper.getMainLooper())
    private var ignoredSystemVolume: Int? = null

    // Equalizer on global output mix (session 0) — applies gain BEFORE the audio
    // reaches HDMI hardware, completely outside Fire OS's blocked volume API path.
    private var eq: Equalizer? = null

    // DynamicsProcessing (API 28+) used solely for step-0 silence: setInputGainAllChannelsTo(-100f)
    // bypasses the Fire OS AudioManager mute block entirely.
    private var dp: DynamicsProcessing? = null

    // HUD overlay
    private var overlayView: View? = null
    private var dismissRunnable: Runnable? = null

    // -------------------------------------------------------------------------
    // BroadcastReceiver — detects button direction (+1 / -1)
    // -------------------------------------------------------------------------

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val streamType = intent.getIntExtra(EXTRA_STREAM_TYPE, -1)
            if (streamType != AudioManager.STREAM_MUSIC) return
            val newVol  = intent.getIntExtra(EXTRA_NEW_VOL,  -1)
            val prevVol = intent.getIntExtra(EXTRA_PREV_VOL, -1)
            if (newVol < 0 || prevVol < 0 || newVol == prevVol) return
            if (ignoredSystemVolume == newVol) {
                ignoredSystemVolume = null
                Log.d(TAG, "broadcast: ignoring app-forced raw volume change to $newVol")
                return
            }
            val delta = if (newVol > prevVol) +1 else -1
            Log.d(TAG, "broadcast: prev=$prevVol new=$newVol delta=$delta")
            handleVolumePress(delta)
        }
    }

    // -------------------------------------------------------------------------
    // Lifecycle
    // -------------------------------------------------------------------------

    override fun onCreate() {
        super.onCreate()
        prefs = VolumePrefs(this)
        am    = getSystemService(AUDIO_SERVICE) as AudioManager
        wm    = getSystemService(WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIF_ID, buildNotification())

        initEqualizer()
        initDynamicsProcessing()
        registerReceiver(volumeReceiver, IntentFilter(ACTION_VOLUME_CHANGED))
        applyVolume(prefs.currentStep, prefs.maxSteps)

        return START_STICKY
    }

    override fun onDestroy() {
        try { unregisterReceiver(volumeReceiver) } catch (_: Exception) {}
        releaseEqualizer()
        releaseDynamicsProcessing()
        removeOverlay()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // -------------------------------------------------------------------------
    // Equalizer — the only path that bypasses Fire OS's "ignore set volume" block
    // -------------------------------------------------------------------------

    private fun initEqualizer() {
        try {
            eq = Equalizer(Int.MAX_VALUE, 0).apply { enabled = true }
            Log.d(TAG, "EQ ready: bands=${eq?.numberOfBands} range=${eq?.bandLevelRange?.contentToString()}")
            applyVolume(prefs.currentStep, prefs.maxSteps)
        } catch (e: Exception) {
            Log.e(TAG, "EQ init failed: $e")
            eq = null
        }
    }

    private fun initDynamicsProcessing() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        try {
            val config = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                1, false, 0, false, 0, false, 0, false
            ).build()
            dp = DynamicsProcessing(Int.MAX_VALUE - 1, 0, config).apply { enabled = true }
            Log.d(TAG, "DP ready for mute control")
        } catch (e: Exception) {
            Log.e(TAG, "DP init failed: $e")
            dp = null
        }
    }

    private fun releaseDynamicsProcessing() {
        dp?.let {
            try {
                it.setInputGainAllChannelsTo(0f)
                it.enabled = false
                it.release()
            } catch (_: Exception) {}
        }
        dp = null
    }

    private fun releaseEqualizer() {
        eq?.let { e ->
            try {
                // Restore flat response before releasing so audio isn't stuck quiet
                for (b in 0 until e.numberOfBands) e.setBandLevel(b.toShort(), 0)
                e.enabled = false
                e.release()
            } catch (_: Exception) {}
        }
        eq = null
    }

    /**
     * Maps [step] (0..maxSteps) onto the real Fire TV music-stream range and uses
     * EQ attenuation to create smaller sub-steps between the underlying integer
     * system-volume buckets.
     */
    private fun applyVolume(step: Int, maxSteps: Int) {
        if (maxSteps <= 0) return
        val clamped  = step.coerceIn(0, maxSteps)
        val rawMax = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val fraction = clamped.toFloat() / maxSteps
        val perceptualFraction = perceivedLoudnessFraction(fraction)
        val exactRawPosition = perceptualFraction * rawMax
        val rawFloor = floor(exactRawPosition).toInt().coerceIn(0, rawMax)
        // For sub-max steps, cap rawTarget one below the hardware ceiling so that
        // a volume-up press always produces a detectable broadcast (the system can't
        // broadcast a change when it is already at rawMax, which would freeze navigation).
        val rawCeiling = if (clamped < maxSteps) (rawMax - 1).coerceAtLeast(0) else rawMax
        val rawTarget = ceil(exactRawPosition).toInt().coerceIn(0, rawCeiling)
        val bucketFraction = when {
            clamped <= 0 -> 0f
            rawTarget == rawFloor -> 1f
            else -> (exactRawPosition - rawFloor).coerceIn(0f, 1f)
        }

        setRawSystemVolume(rawTarget)

        // True silence at step 0 via DynamicsProcessing input gain (API 28+).
        // AudioManager mute APIs are blocked by Fire OS on HDMI streams.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try { dp?.setInputGainAllChannelsTo(if (clamped == 0) -100f else 0f) } catch (_: Exception) {}
        }

        val equalizer = eq ?: run {
            Log.w(TAG, "EQ not available; only mute/unmute applied")
            return
        }

        val minMb = equalizer.bandLevelRange[0].toInt()  // typically -1500 mB = -15 dB
        val shapedFraction = shapedVolumeFraction(bucketFraction)
        // Inside each raw system-volume bucket, EQ attenuation fills the gap
        // between the previous whole-number level and the next one.
        val gainMb = if (clamped == 0) {
            minMb.toShort()
        } else {
            (minMb * (1f - shapedFraction)).toInt().toShort()
        }

        for (b in 0 until equalizer.numberOfBands) {
            try { equalizer.setBandLevel(b.toShort(), gainMb) } catch (_: Exception) {}
        }
        Log.d(
            TAG,
            "applyVolume: step=$clamped/$maxSteps fraction=$fraction perceptualFraction=$perceptualFraction raw=$rawTarget/$rawMax ceiling=$rawCeiling exact=$exactRawPosition floor=$rawFloor bucketFraction=$bucketFraction shapedFraction=$shapedFraction gainMb=$gainMb muted=${clamped==0}"
        )
    }

    private fun setRawSystemVolume(target: Int) {
        val clampedTarget = target.coerceAtLeast(0)
        val current = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (current == clampedTarget) return

        ignoredSystemVolume = clampedTarget
        try {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, clampedTarget, 0)
        } catch (e: Exception) {
            ignoredSystemVolume = null
            Log.w(TAG, "setRawSystemVolume failed", e)
        }
    }

    private fun shapedVolumeFraction(fraction: Float): Float {
        val clamped = fraction.coerceIn(0f, 1f)
        return clamped * clamped * (3f - (2f * clamped))
    }

    private fun perceivedLoudnessFraction(fraction: Float): Float {
        val clamped = fraction.coerceIn(0f, 1f)
        return clamped.pow(PERCEPTUAL_CURVE_POWER)
    }

    // -------------------------------------------------------------------------
    // Volume logic
    // -------------------------------------------------------------------------

    private fun handleVolumePress(delta: Int) {
        val maxSteps = prefs.maxSteps
        val newStep  = (prefs.currentStep + delta).coerceIn(0, maxSteps)
        prefs.currentStep = newStep

        applyVolume(newStep, maxSteps)
        updateNotification(newStep, maxSteps)
        showFeedback(newStep, maxSteps)
    }

    // -------------------------------------------------------------------------
    // Visual feedback
    // -------------------------------------------------------------------------

    private fun showFeedback(step: Int, maxSteps: Int) {
        if (Settings.canDrawOverlays(this)) {
            showOverlay(step, maxSteps)
        } else {
            Toast.makeText(this, "Vol $step / $maxSteps", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showOverlay(step: Int, maxSteps: Int) {
        dismissRunnable?.let { handler.removeCallbacks(it) }
        dismissRunnable = null

        if (overlayView == null) {
            @Suppress("DEPRECATION")
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                WindowManager.LayoutParams.TYPE_SYSTEM_ALERT

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            params.gravity = Gravity.END or Gravity.CENTER_VERTICAL
            params.x = 0
            val view = LayoutInflater.from(this).inflate(R.layout.overlay_volume, null)
            try {
                wm.addView(view, params)
                overlayView = view
                view.alpha = 0f
                view.animate().alpha(1f).setDuration(150).start()
            } catch (e: Exception) {
                Toast.makeText(this, "Vol $step / $maxSteps", Toast.LENGTH_SHORT).show()
                return
            }
        } else {
            overlayView?.animate()?.cancel()
            overlayView?.alpha = 1f
        }

        overlayView?.apply {
            val metrics = resources.displayMetrics
            val screenHeight = metrics.heightPixels
            val screenWidth = metrics.widthPixels

            val panelWidth = (screenWidth * 0.135f).toInt()
            val panelHeight = (screenHeight * 0.56f).toInt()
            val progressWidth = (panelWidth * 0.34f).toInt()
            val progressHeight = (panelHeight * 0.62f).toInt()
            val contentPaddingStart = (panelWidth * 0.08f).toInt()
            val contentPaddingTop = (panelHeight * 0.045f).toInt()
            val contentPaddingEnd = (panelWidth * 0.02f).toInt()
            val contentPaddingBottom = (panelHeight * 0.04f).toInt()
            val stepTextSizePx = panelHeight * 0.17f

            val overlayPanel = findViewById<View>(R.id.overlayPanel)
            overlayPanel.layoutParams = overlayPanel.layoutParams.apply {
                width = panelWidth
                height = panelHeight
            }
            findViewById<View>(R.id.overlayContent).setPadding(
                contentPaddingStart,
                contentPaddingTop,
                contentPaddingEnd,
                contentPaddingBottom
            )

            val progressFrame = findViewById<View>(R.id.progressFrame)
            progressFrame.layoutParams = progressFrame.layoutParams.apply {
                width = progressWidth
                height = progressHeight
            }

            val progressFill = findViewById<View>(R.id.progressFill)
            progressFill.layoutParams = progressFill.layoutParams.apply {
                width = progressWidth
                height = (progressHeight * (step.coerceIn(0, maxSteps) / maxSteps.toFloat())).toInt()
            }
            progressFill.requestLayout()

            findViewById<TextView>(R.id.tvStep).apply {
                text = step.toString()
                setTextSize(TypedValue.COMPLEX_UNIT_PX, stepTextSizePx)
                minWidth = panelWidth - contentPaddingStart - contentPaddingEnd
                minHeight = (panelHeight * 0.18f).toInt()
            }
        }

        val runnable = Runnable {
            overlayView?.animate()
                ?.alpha(0f)?.setDuration(200)
                ?.withEndAction { removeOverlay() }?.start()
            dismissRunnable = null
        }
        dismissRunnable = runnable
        handler.postDelayed(runnable, 1500)
    }

    private fun removeOverlay() {
        overlayView?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        overlayView = null
    }

    // -------------------------------------------------------------------------
    // Notification
    // -------------------------------------------------------------------------

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID, "FireVol Service", NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "FireVol volume control active"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(
        step: Int     = prefs.currentStep,
        maxSteps: Int = prefs.maxSteps
    ): Notification {
        val pi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("FireVol active")
            .setContentText("$step / $maxSteps steps")
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentIntent(pi)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    fun updateNotification(step: Int, maxSteps: Int) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIF_ID, buildNotification(step, maxSteps))
    }
}
