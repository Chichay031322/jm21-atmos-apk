package com.fiio.jm21atmos

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var masterSwitch: Switch
    private val sliders = mutableListOf<SeekBar>()
    private val valueLabels = mutableListOf<TextView>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }

        val root = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#10131A")) }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 44, 44, 64)
        }

        val title = TextView(this).apply {
            text = "JM21 Atmos Pro (No-Root)"
            textSize = 22f
            setTextColor(Color.WHITE)
        }
        container.addView(title)

        statusText = TextView(this).apply {
            text = "Status: ${AtmosDspService.engineMode}"
            textSize = 13f
            setTextColor(Color.parseColor("#58D68D"))
            setPadding(0, 8, 0, 24)
        }
        container.addView(statusText)

        masterSwitch = Switch(this).apply {
            text = "Enable System-Wide Atmos & Tube DSP"
            textSize = 16f
            setTextColor(Color.WHITE)
            isChecked = AtmosDspService.isRunning
            setPadding(0, 12, 0, 28)
            setOnCheckedChangeListener { _, checked ->
                if (checked) startOrUpdateDsp() else stopDsp()
            }
        }
        container.addView(masterSwitch)

        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        presetRow.addView(makePresetBtn("Dolby Wide") {
            applyValues(5.5f, 3.0f, 2.5f, 2.0f, 3.5f, 800)
        })
        presetRow.addView(makePresetBtn("Tube Slam") {
            applyValues(7.0f, 4.5f, 4.0f, 1.5f, 2.5f, 600)
        })
        presetRow.addView(makePresetBtn("Flat") {
            applyValues(0f, 0f, 0f, 0f, 0f, 0)
        })
        container.addView(presetRow)

        addDbSlider(container, "Sub-Bass Rumble (31-62Hz)", AtmosDspService.subBassDb) {
            AtmosDspService.subBassDb = it; if (masterSwitch.isChecked) startOrUpdateDsp()
        }
        addDbSlider(container, "Mid-Bass Slam (125Hz)", AtmosDspService.midBassDb) {
            AtmosDspService.midBassDb = it; if (masterSwitch.isChecked) startOrUpdateDsp()
        }
        addDbSlider(container, "Tube Harmonic Warmth (250Hz)", AtmosDspService.tubeWarmthDb) {
            AtmosDspService.tubeWarmthDb = it; if (masterSwitch.isChecked) startOrUpdateDsp()
        }
        addDbSlider(container, "Vocal Clarity (2k-4kHz)", AtmosDspService.vocalDb) {
            AtmosDspService.vocalDb = it; if (masterSwitch.isChecked) startOrUpdateDsp()
        }
        addDbSlider(container, "Air & Treble Sparkle (8k-16kHz)", AtmosDspService.airTrebleDb) {
            AtmosDspService.airTrebleDb = it; if (masterSwitch.isChecked) startOrUpdateDsp()
        }
        addVirtualizerSlider(container, "Dolby Surround Width", AtmosDspService.surroundStrength) {
            AtmosDspService.surroundStrength = it; if (masterSwitch.isChecked) startOrUpdateDsp()
        }

        val note = TextView(this).apply {
            text = "Tip: Works across FiiO Music, Poweramp, Spotify & YouTube. In FiiO Music, keep 'All to DSD' OFF so Android's global audio mixer stays active."
            textSize = 12f
            setTextColor(Color.parseColor("#9AA4B2"))
            setPadding(0, 32, 0, 0)
        }
        container.addView(note)

        root.addView(container)
        setContentView(root)
    }

    private fun makePresetBtn(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 12f
            setOnClickListener {
                onClick()
                if (!masterSwitch.isChecked) masterSwitch.isChecked = true else startOrUpdateDsp()
            }
        }
    }

    private fun applyValues(sub: Float, mid: Float, warm: Float, voc: Float, air: Float, virt: Int) {
        AtmosDspService.subBassDb = sub
        AtmosDspService.midBassDb = mid
        AtmosDspService.tubeWarmthDb = warm
        AtmosDspService.vocalDb = voc
        AtmosDspService.airTrebleDb = air
        AtmosDspService.surroundStrength = virt

        val vals = listOf(sub, mid, warm, voc, air)
        for (i in vals.indices) {
            sliders[i].progress = ((vals[i] + 5f) * 10f).toInt()
            valueLabels[i].text = String.format("%+.1f dB", vals[i])
        }
        sliders[5].progress = virt
        valueLabels[5].text = "${virt / 10}%"
    }

    private fun addDbSlider(parent: LinearLayout, title: String, initialDb: Float, onChange: (Float) -> Unit) {
        val header = TextView(this).apply {
            text = title
            setTextColor(Color.parseColor("#D0D7DE"))
            setPadding(0, 24, 0, 4)
        }
        val valView = TextView(this).apply {
            text = String.format("%+.1f dB", initialDb)
            setTextColor(Color.parseColor("#64B5F6"))
        }
        val seek = SeekBar(this).apply {
            max = 150 // -5.0 dB to +10.0 dB
            progress = ((initialDb + 5f) * 10f).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val db = (p / 10f) - 5f
                    valView.text = String.format("%+.1f dB", db)
                    if (fromUser) onChange(db)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        sliders.add(seek)
        valueLabels.add(valView)
        parent.addView(header)
        parent.addView(valView)
        parent.addView(seek)
    }

    private fun addVirtualizerSlider(parent: LinearLayout, title: String, initialVal: Int, onChange: (Int) -> Unit) {
        val header = TextView(this).apply {
            text = title
            setTextColor(Color.parseColor("#D0D7DE"))
            setPadding(0, 24, 0, 4)
        }
        val valView = TextView(this).apply {
            text = "${initialVal / 10}%"
            setTextColor(Color.parseColor("#64B5F6"))
        }
        val seek = SeekBar(this).apply {
            max = 1000
            progress = initialVal
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    valView.text = "${p / 10}%"
                    if (fromUser) onChange(p)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        sliders.add(seek)
        valueLabels.add(valView)
        parent.addView(header)
        parent.addView(valView)
        parent.addView(seek)
    }

    private fun startOrUpdateDsp() {
        val intent = Intent(this, AtmosDspService::class.java).apply {
            action = AtmosDspService.ACTION_UPDATE
        }
        ContextCompat.startForegroundService(this, intent)
        statusText.postDelayed({
            statusText.text = "Status: ${AtmosDspService.engineMode}"
        }, 300)
    }

    private fun stopDsp() {
        val intent = Intent(this, AtmosDspService::class.java).apply {
            action = AtmosDspService.ACTION_STOP
        }
        startService(intent)
        statusText.text = "Status: Stopped"
    }
}
