package com.moviepundit.phone

import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class SettingsActivity : AppCompatActivity() {

    private lateinit var btnAdBlockMode: Button
    private lateinit var defaultServerRow: LinearLayout
    private lateinit var tmdbKeyInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        btnAdBlockMode = findViewById(R.id.btnAdBlockMode)
        defaultServerRow = findViewById(R.id.defaultServerRow)
        tmdbKeyInput = findViewById(R.id.tmdbKeyInput)

        tmdbKeyInput.setText(Store.getCustomTmdbKey(this))
        renderAdBlockButton()
        renderDefaultServers()

        findViewById<Button>(R.id.settingsBack).setOnClickListener { finish() }

        btnAdBlockMode.setOnClickListener {
            val next = Store.getAdBlockMode(this).next()
            Store.setAdBlockMode(this, next)
            renderAdBlockButton()
        }

        findViewById<Button>(R.id.btnSaveKey).setOnClickListener {
            Store.setCustomTmdbKey(this, tmdbKeyInput.text.toString())
            Toast.makeText(this, "TMDB API key saved", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnClearHistory).setOnClickListener {
            Store.clearHistory(this)
            Toast.makeText(this, "Watch history cleared", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnClearWatchlist).setOnClickListener {
            Store.clearWatchlist(this)
            Toast.makeText(this, "Watchlist cleared", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnReset).setOnClickListener {
            Store.resetSettings(this)
            tmdbKeyInput.setText("")
            renderAdBlockButton()
            renderDefaultServers()
            Toast.makeText(this, "Defaults restored", Toast.LENGTH_SHORT).show()
        }
    }

    private fun renderAdBlockButton() {
        val mode = Store.getAdBlockMode(this)
        btnAdBlockMode.text = "Ad-Blocker: ${mode.label}  (Tap to switch)"
        val color = when (mode) {
            AdBlockMode.STRICT -> R.color.mp_green
            AdBlockMode.STANDARD -> R.color.mp_amber
            AdBlockMode.OFF -> R.color.mp_ink_muted
        }
        btnAdBlockMode.setTextColor(ContextCompat.getColor(this, color))
    }

    private fun renderDefaultServers() {
        defaultServerRow.removeAllViews()
        val currentDefault = Store.getDefaultProviderId(this)
        val h = (38 * resources.displayMetrics.density).toInt()
        Store.getEnabledProviders(this).forEach { p ->
            val btn = Button(this).apply {
                text = p.name
                isAllCaps = false
                textSize = 12f
                minWidth = 0
                setTextColor(ContextCompat.getColor(this@SettingsActivity, R.color.mp_ink))
                setBackgroundResource(R.drawable.btn_selector)
                setPadding(22, 0, 22, 0)
                isSelected = p.id == currentDefault
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, h).apply {
                    marginEnd = 8
                }
                setOnClickListener {
                    Store.setDefaultProviderId(this@SettingsActivity, p.id)
                    renderDefaultServers()
                    Toast.makeText(this@SettingsActivity, "Default server: ${p.name}", Toast.LENGTH_SHORT).show()
                }
            }
            defaultServerRow.addView(btn)
        }
    }
}
