package com.manish.firevol.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.manish.firevol.R
import com.manish.firevol.service.VolumeService
import com.manish.firevol.util.VolumePrefs
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: VolumePrefs

    private lateinit var tvStatus: TextView
    private lateinit var tvCurrentVolume: TextView
    private lateinit var tvMaxSteps: TextView
    private lateinit var tvMapping: TextView
    private lateinit var tvRangeHint: TextView
    private lateinit var tvAudioRoute: TextView
    private lateinit var tvSystemVolume: TextView
    private lateinit var btnToggle: Button
    private lateinit var btnDecrement: Button
    private lateinit var btnIncrement: Button
    private lateinit var btnApplyCurrentStep: Button
    private lateinit var btnOverlayPermission: Button
    private lateinit var am: AudioManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = VolumePrefs(this)
        am = getSystemService(AUDIO_SERVICE) as AudioManager

        tvStatus             = findViewById(R.id.tvStatus)
        tvCurrentVolume      = findViewById(R.id.tvCurrentVolume)
        tvMaxSteps           = findViewById(R.id.tvMaxSteps)
        tvMapping            = findViewById(R.id.tvMapping)
        tvRangeHint          = findViewById(R.id.tvRangeHint)
        tvAudioRoute         = findViewById(R.id.tvAudioRoute)
        tvSystemVolume       = findViewById(R.id.tvSystemVolume)
        btnToggle            = findViewById(R.id.btnToggle)
        btnDecrement         = findViewById(R.id.btnDecrement)
        btnIncrement         = findViewById(R.id.btnIncrement)
        btnApplyCurrentStep  = findViewById(R.id.btnApplyCurrentStep)
        btnOverlayPermission = findViewById(R.id.btnOverlayPermission)

        btnToggle.setOnClickListener { toggleService() }
        btnDecrement.setOnClickListener { adjustMaxSteps(-1) }
        btnIncrement.setOnClickListener { adjustMaxSteps(1) }
        btnApplyCurrentStep.setOnClickListener { applyCurrentStepToSystem() }
        btnOverlayPermission.setOnClickListener { openOverlaySettings() }
    }

    override fun onResume() {
        super.onResume()
        updateUI()
        btnToggle.requestFocus()
    }

    private fun toggleService() {
        if (!prefs.serviceEnabled) {
            prefs.serviceEnabled = true
            val intent = Intent(this, VolumeService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
            else startService(intent)
        } else {
            prefs.serviceEnabled = false
            stopService(Intent(this, VolumeService::class.java))
        }
        updateUI()
    }

    private fun adjustMaxSteps(delta: Int) {
        val oldMax = prefs.maxSteps
        val oldStep = prefs.currentStep
        val newMax = (prefs.maxSteps + delta).coerceIn(VolumePrefs.MIN_STEPS, VolumePrefs.MAX_STEPS)
        prefs.maxSteps = newMax
        prefs.currentStep = if (oldMax <= 0) {
            0
        } else {
            ((oldStep.toFloat() / oldMax) * newMax).roundToInt().coerceIn(0, newMax)
        }
        refreshServiceIfEnabled()
        updateUI()
    }

    private fun openOverlaySettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "Permission is already granted on this device.", Toast.LENGTH_LONG).show()
        }
    }

    private fun applyCurrentStepToSystem() {
        if (prefs.serviceEnabled) {
            refreshServiceIfEnabled()
            Toast.makeText(this, "Applied mapped volume ${prefs.currentStep} / ${prefs.maxSteps}", Toast.LENGTH_SHORT).show()
        } else {
            val rawMax = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val target = prefs.toInternalVolume(prefs.currentStep, prefs.maxSteps, rawMax)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            val actual = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            Toast.makeText(this, "Applied raw volume $actual / $rawMax", Toast.LENGTH_SHORT).show()
        }
        updateUI()
    }

    private fun refreshServiceIfEnabled() {
        if (!prefs.serviceEnabled) return
        val intent = Intent(this, VolumeService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
        else startService(intent)
    }

    private fun updateUI() {
        val maxSteps    = prefs.maxSteps
        val currentStep = prefs.currentStep
        val enabled     = prefs.serviceEnabled
        val rawCurrent  = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val rawMax      = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)

        tvStatus.text = if (enabled) "Status: Active" else "Status: Inactive"
        btnToggle.text = if (enabled) "Disable Service" else "Enable Service"
        tvCurrentVolume.text = "Volume: $currentStep / $maxSteps steps"
        tvMaxSteps.text = maxSteps.toString()
        tvRangeHint.text = "Adjust between ${VolumePrefs.MIN_STEPS} and ${VolumePrefs.MAX_STEPS} steps. 25 or 30 works well for finer control."

        val ratio = if (maxSteps > 0) rawMax.toDouble() / maxSteps else 0.0
        tvMapping.text = "Each app step spans about ${"%.2f".format(ratio)} raw Fire TV levels, with in-between DSP smoothing"
        tvAudioRoute.text = if (am.isVolumeFixed) {
            "Audio route: fixed-volume HDMI output. FireVol can show steps, but it cannot attenuate the sound on this route."
        } else {
            "Audio route: app-adjustable. FireVol maps your chosen range onto the Fire TV media volume."
        }
        tvSystemVolume.text = "Underlying Fire TV volume: $rawCurrent / $rawMax"

        btnOverlayPermission.text = if (Settings.canDrawOverlays(this))
            "Overlay Permission: Granted"
        else
            "Grant Overlay Permission"
    }
}
