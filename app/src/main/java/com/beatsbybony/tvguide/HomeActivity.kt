package com.beatsbybony.tvguide

import android.app.Activity
import android.app.AlertDialog
import android.app.WallpaperManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Optional replacement home screen for Fire OS / Android TV.
 * It never changes the system launcher automatically; the user must choose it
 * as the Home app if Fire OS exposes that setting.
 */
class HomeActivity : Activity() {
    private lateinit var root: LinearLayout
    private lateinit var dateTime: TextView
    private lateinit var weather: TextView
    private lateinit var appRow: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private var selected = 0
    private val launchableApps = mutableListOf<android.content.pm.ResolveInfo>()

    private val clockTick = object : Runnable {
        override fun run() {
            val now = Date()
            dateTime.text = SimpleDateFormat("EEE, MMM d     h:mm a", Locale.US).format(now)
            handler.postDelayed(this, 30_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(42), dp(24), dp(42), dp(26))
            background = seasonalBackground()
            isFocusableInTouchMode = true
        }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        dateTime = TextView(this).apply {
            textSize = 27f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        weather = TextView(this).apply {
            text = "Weather loading…"
            textSize = 19f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(12), dp(20), dp(12))
            background = panelBackground()
        }
        top.addView(dateTime, LinearLayout.LayoutParams(0, dp(66), 1f))
        top.addView(weather, LinearLayout.LayoutParams(dp(250), dp(66)))
        root.addView(top)

        val spacer = View(this)
        root.addView(spacer, LinearLayout.LayoutParams(1, 0, 1f))

        val navTitle = TextView(this).apply {
            text = "HOME"
            textSize = 15f
            letterSpacing = 0.24f
            setTextColor(Color.rgb(80, 226, 255))
            setPadding(0, 0, 0, dp(12))
        }
        root.addView(navTitle)

        appRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        root.addView(appRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(190)
        ))

        val recentTitle = TextView(this).apply {
            text = "RECENTLY USED"
            textSize = 17f
            setTextColor(Color.WHITE)
            setPadding(0, dp(26), 0, dp(10))
        }
        root.addView(recentTitle)
        val footer = TextView(this).apply {
            text = "Apps     •     Favorites     •     Settings"
            textSize = 15f
            setTextColor(Color.LTGRAY)
            setPadding(0, dp(8), 0, 0)
        }
        root.addView(footer)
        setContentView(root)

        loadApps()
        updateClock()
        handler.post(clockTick)
        fetchWeather()
        root.requestFocus()
    }

    private fun loadApps() {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        launchableApps.clear()
        launchableApps.addAll(pm.queryIntentActivities(intent, 0)
            .filter { it.activityInfo.packageName != packageName }
            .sortedBy { it.loadLabel(pm).toString().lowercase(Locale.US) })
        appRow.removeAllViews()
        val visible = launchableApps.take(7)
        visible.forEachIndexed { index, info ->
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isFocusable = true
                isClickable = true
                background = tileBackground(false)
                setPadding(dp(8), dp(12), dp(8), dp(12))
                onFocusChangeListener = View.OnFocusChangeListener { v, hasFocus ->
                    v.background = tileBackground(hasFocus)
                    if (hasFocus) selected = index
                }
                setOnClickListener { launchApp(info) }
                setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN &&
                        (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                        launchApp(info); true
                    } else false
                }
            }
            val icon = ImageView(this).apply {
                setImageDrawable(info.loadIcon(pm))
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            tile.addView(icon, LinearLayout.LayoutParams(dp(66), dp(66)))
            val label = TextView(this).apply {
                text = info.loadLabel(pm).toString()
                textSize = 15f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                maxLines = 2
                setPadding(0, dp(9), 0, 0)
            }
            tile.addView(label, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42)
            ))
            val lp = LinearLayout.LayoutParams(0, dp(170), 1f)
            lp.marginEnd = dp(12)
            appRow.addView(tile, lp)
        }
        if (visible.isNotEmpty()) appRow.getChildAt(0).requestFocus()
    }

    private fun launchApp(info: android.content.pm.ResolveInfo) {
        val launch = packageManager.getLaunchIntentForPackage(info.activityInfo.packageName)
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launch)
        }
    }

    private fun updateClock() {
        dateTime.text = SimpleDateFormat("EEE, MMM d     h:mm a", Locale.US).format(Date())
    }

    private fun fetchWeather() {
        thread(name = "home-weather") {
            try {
                val url = URL("https://api.open-meteo.com/v1/forecast?latitude=40.5992&longitude=-77.5714&current=temperature_2m,weather_code&temperature_unit=fahrenheit")
                val connection = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6000
                    readTimeout = 6000
                }
                val json = connection.inputStream.bufferedReader().use { it.readText() }
                connection.disconnect()
                val current = JSONObject(json).getJSONObject("current")
                val temp = current.getDouble("temperature_2m").toInt()
                val code = current.getInt("weather_code")
                val condition = when (code) {
                    0 -> "Clear"
                    1, 2 -> "Partly cloudy"
                    3 -> "Cloudy"
                    45, 48 -> "Fog"
                    51, 53, 55, 61, 63, 65 -> "Rain"
                    71, 73, 75, 77, 85, 86 -> "Snow"
                    95, 96, 99 -> "Storms"
                    else -> "Current weather"
                }
                runOnUiThread { weather.text = "$temp°F  •  $condition\nLewistown, PA" }
            } catch (_: Exception) {
                runOnUiThread { weather.text = "Weather unavailable\nLewistown, PA" }
            }
        }
    }

    private fun seasonalBackground(): GradientDrawable {
        val month = Calendar.getInstance().get(Calendar.MONTH)
        val colors = when (month) {
            Calendar.DECEMBER, Calendar.JANUARY, Calendar.FEBRUARY ->
                intArrayOf(Color.rgb(5, 12, 43), Color.rgb(20, 28, 75), Color.rgb(8, 4, 28))
            Calendar.MARCH, Calendar.APRIL, Calendar.MAY ->
                intArrayOf(Color.rgb(20, 13, 55), Color.rgb(76, 35, 91), Color.rgb(8, 8, 32))
            Calendar.JUNE, Calendar.JULY, Calendar.AUGUST ->
                intArrayOf(Color.rgb(11, 12, 57), Color.rgb(69, 23, 100), Color.rgb(8, 4, 31))
            else ->
                intArrayOf(Color.rgb(37, 13, 48), Color.rgb(100, 35, 47), Color.rgb(12, 5, 29))
        }
        return GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
            cornerRadius = dp(0).toFloat()
        }
    }

    private fun panelBackground() = GradientDrawable().apply {
        setColor(Color.argb(185, 12, 10, 48))
        setStroke(dp(2), Color.rgb(36, 190, 255))
        cornerRadius = dp(14).toFloat()
    }

    private fun tileBackground(focused: Boolean) = GradientDrawable().apply {
        setColor(if (focused) Color.rgb(67, 15, 125) else Color.argb(190, 10, 9, 39))
        setStroke(dp(if (focused) 3 else 1),
            if (focused) Color.rgb(48, 225, 255) else Color.rgb(103, 49, 190))
        cornerRadius = dp(15).toFloat()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    override fun onResume() {
        super.onResume()
        updateClock()
        if (::root.isInitialized) loadApps()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
