package com.beatsbybony.tvguide

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** Optional Fire TV home screen. Fire OS may still restrict HOME-key/default-launcher selection. */
class HomeActivity : Activity() {
    private lateinit var root: LinearLayout
    private lateinit var dateTime: TextView
    private lateinit var weather: TextView
    private lateinit var favoritesRow: LinearLayout
    private lateinit var recentRow: LinearLayout
    private lateinit var allAppsRow: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("launcher_home", MODE_PRIVATE) }
    private val apps = mutableListOf<android.content.pm.ResolveInfo>()
    private val appByPackage = mutableMapOf<String, android.content.pm.ResolveInfo>()
    private val pm by lazy { packageManager }

    private val clockTick = object : Runnable {
        override fun run() {
            updateClock()
            handler.postDelayed(this, 30_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(38), dp(18), dp(38), dp(18))
            background = SeasonalWallpaper()
            isFocusableInTouchMode = true
        }

        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        dateTime = TextView(this).apply {
            textSize = 25f; setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        weather = TextView(this).apply {
            text = "Weather loading…"; textSize = 17f; setTextColor(Color.WHITE)
            gravity = Gravity.CENTER; setPadding(dp(16), dp(8), dp(16), dp(8))
            background = panelBackground()
        }
        val settings = actionText("SETTINGS") { showSettings() }
        top.addView(dateTime, LinearLayout.LayoutParams(0, dp(56), 1f))
        top.addView(weather, LinearLayout.LayoutParams(dp(220), dp(56)))
        val settingsLp = LinearLayout.LayoutParams(dp(116), dp(52))
        settingsLp.marginStart = dp(12)
        top.addView(settings, settingsLp)
        root.addView(top)

        val scroll = ScrollView(this).apply { isFillViewport = false; clipToPadding = false }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        favoritesRow = addSection(content, "FAVORITES", "Hold OK on an app to add or remove it")
        recentRow = addSection(content, "RECENTLY USED", "Your last opened apps appear here")
        allAppsRow = addSection(content, "ALL APPS", "Scroll sideways to see every installed app")

        setContentView(root)
        loadApps()
        updateClock()
        handler.postDelayed(clockTick, 30_000)
        fetchWeather()
        root.requestFocus()
    }

    private fun addSection(parent: LinearLayout, heading: String, hint: String): LinearLayout {
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val title = TextView(this).apply {
            text = heading; textSize = 15f; letterSpacing = .18f
            setTextColor(Color.rgb(91, 226, 255)); setTypeface(null, Typeface.BOLD)
        }
        val note = TextView(this).apply {
            text = hint; textSize = 11f; setTextColor(Color.LTGRAY); gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(title)
        header.addView(note, LinearLayout.LayoutParams(0, dp(28), 1f).apply { marginStart = dp(14) })
        parent.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(28)).apply {
            topMargin = dp(12)
        })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val horizontal = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = false
            clipToPadding = false
            addView(row, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(116)))
        }
        parent.addView(horizontal, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(116)))
        return row
    }

    private fun loadApps() {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        apps.clear()
        val discovered = pm.queryIntentActivities(intent, 0)
            .filter { it.activityInfo.packageName != packageName }
            .distinctBy { it.activityInfo.packageName }
        val savedOrder = prefs.getString("app_order", "").orEmpty().split("|").filter { it.isNotBlank() }
        val byPackage = discovered.associateBy { it.activityInfo.packageName }
        val ordered = savedOrder.mapNotNull { byPackage[it] }.toMutableList()
        val alreadyOrdered = ordered.map { it.activityInfo.packageName }.toSet()
        ordered.addAll(discovered.filter { it.activityInfo.packageName !in alreadyOrdered }
            .sortedBy { it.loadLabel(pm).toString().lowercase(Locale.US) })
        apps.addAll(ordered)
        appByPackage.clear()
        apps.forEach { appByPackage[it.activityInfo.packageName] = it }
        rebuildRows()
    }

    private fun rebuildRows() {
        if (!::favoritesRow.isInitialized || !::recentRow.isInitialized || !::allAppsRow.isInitialized) return
        favoritesRow.removeAllViews()
        recentRow.removeAllViews()
        allAppsRow.removeAllViews()

        val favoritePackages = prefs.getStringSet("favorites", emptySet()) ?: emptySet()
        val recentPackages = prefs.getString("recent", "").orEmpty().split("|").filter { it.isNotBlank() }
        val favoriteApps = apps.filter { favoritePackages.contains(it.activityInfo.packageName) }
        val recentApps = recentPackages.distinct().mapNotNull { appByPackage[it] }

        if (favoriteApps.isEmpty()) addEmptyMessage(favoritesRow, "No favorites yet — hold OK on an app below")
        else favoriteApps.forEach { favoritesRow.addView(createTile(it, true)) }

        if (recentApps.isEmpty()) addEmptyMessage(recentRow, "Apps you open will show up here")
        else recentApps.take(8).forEach { recentRow.addView(createTile(it, false)) }

        if (apps.isEmpty()) addEmptyMessage(allAppsRow, "No launchable apps were found")
        else apps.forEach { allAppsRow.addView(createTile(it, favoritePackages.contains(it.activityInfo.packageName))) }
    }

    private fun addEmptyMessage(row: LinearLayout, message: String) {
        row.addView(TextView(this).apply {
            text = message; textSize = 14f; setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(8), 0)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(100)))
    }

    private fun createTile(info: android.content.pm.ResolveInfo, favorite: Boolean): View {
        val pkg = info.activityInfo.packageName
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isFocusable = true
            isClickable = true
            isLongClickable = true
            background = tileBackground(false)
            setPadding(dp(7), dp(6), dp(7), dp(5))
            onFocusChangeListener = View.OnFocusChangeListener { v, focused -> v.background = tileBackground(focused) }
            setOnClickListener { launchApp(info) }
            var longPressHandled = false
            setOnLongClickListener {
                longPressHandled = true
                showAppOptions(info)
                true
            }
            setOnKeyListener { _, keyCode, event ->
                if ((keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) &&
                    event.action == KeyEvent.ACTION_DOWN && event.isLongPress && !longPressHandled) {
                    longPressHandled = true
                    showAppOptions(info)
                    true
                } else {
                    if (event.action == KeyEvent.ACTION_UP) longPressHandled = false
                    false
                }
            }
            contentDescription = info.loadLabel(pm).toString() + if (favorite) ", favorite. Hold select for app options." else ". Hold select for app options."
        }
        val icon = ImageView(this).apply {
            setImageDrawable(info.loadIcon(pm))
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        tile.addView(icon, LinearLayout.LayoutParams(dp(48), dp(48)))
        val label = TextView(this).apply {
            text = info.loadLabel(pm).toString() + if (favorite) " ★" else ""
            textSize = 12f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            maxLines = 2; setPadding(0, dp(3), 0, 0)
        }
        tile.addView(label, LinearLayout.LayoutParams(dp(106), dp(34)))
        return tile
    }

    private fun showAppOptions(info: android.content.pm.ResolveInfo) {
        val pkg = info.activityInfo.packageName
        val orderedPackages = apps.map { it.activityInfo.packageName }.toMutableList()
        val index = orderedPackages.indexOf(pkg)
        val isFavorite = (prefs.getStringSet("favorites", emptySet()) ?: emptySet()).contains(pkg)
        val choices = arrayOf(
            "Move to top", "Move up", "Move down", "Move to bottom",
            if (isFavorite) "Remove from Favorites" else "Add to Favorites"
        )
        AlertDialog.Builder(this)
            .setTitle(info.loadLabel(pm).toString())
            .setItems(choices) { _, which ->
                when (which) {
                    0 -> moveApp(pkg, 0)
                    1 -> if (index > 0) moveApp(pkg, index - 1)
                    2 -> if (index >= 0 && index < orderedPackages.lastIndex) moveApp(pkg, index + 1)
                    3 -> moveApp(pkg, orderedPackages.lastIndex)
                    4 -> toggleFavorite(pkg)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun moveApp(pkg: String, targetIndex: Int) {
        val ordered = apps.map { it.activityInfo.packageName }.toMutableList()
        val oldIndex = ordered.indexOf(pkg)
        if (oldIndex < 0 || ordered.isEmpty()) return
        ordered.removeAt(oldIndex)
        ordered.add(targetIndex.coerceIn(0, ordered.size), pkg)
        prefs.edit().putString("app_order", ordered.joinToString("|")).apply()
        loadApps()
        android.widget.Toast.makeText(this, "App order saved", android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun toggleFavorite(pkg: String) {
        val values = (prefs.getStringSet("favorites", emptySet()) ?: emptySet()).toMutableSet()
        val added = if (values.contains(pkg)) { values.remove(pkg); false } else { values.add(pkg); true }
        prefs.edit().putStringSet("favorites", values).apply()
        rebuildRows()
        android.widget.Toast.makeText(this, if (added) "Added to Favorites" else "Removed from Favorites", android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun launchApp(info: android.content.pm.ResolveInfo) {
        val pkg = info.activityInfo.packageName
        val recent = prefs.getString("recent", "").orEmpty().split("|")
            .filter { it.isNotBlank() && it != pkg }.toMutableList()
        recent.add(0, pkg)
        prefs.edit().putString("recent", recent.take(12).joinToString("|")).apply()
        rebuildRows()
        val launch = pm.getLaunchIntentForPackage(pkg)
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { startActivity(launch) }
            catch (_: Exception) {
                android.widget.Toast.makeText(this, "This app could not be opened", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun actionText(label: String, action: () -> Unit) = TextView(this).apply {
        text = label; textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        isFocusable = true; isClickable = true; background = tileBackground(false)
        setOnFocusChangeListener { v, focused -> v.background = tileBackground(focused) }
        setOnClickListener { action() }
    }

    private fun showSettings() {
        val choices = arrayOf("Arrange apps", "Reset app arrangement", "Refresh weather", "Clear recently used apps", "Reload app list")
        AlertDialog.Builder(this)
            .setTitle("Home settings")
            .setItems(choices) { _, which ->
                when (which) {
                    0 -> showArrangeApps()
                    1 -> AlertDialog.Builder(this).setTitle("Reset app order?")
                        .setMessage("All apps will return to alphabetical order.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Reset") { _, _ -> prefs.edit().remove("app_order").apply(); loadApps() }
                        .show()
                    2 -> { weather.text = "Weather loading…"; fetchWeather() }
                    3 -> { prefs.edit().remove("recent").apply(); rebuildRows() }
                    4 -> loadApps()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showArrangeApps() {
        val labels = apps.map { it.loadLabel(pm).toString() }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Choose an app to arrange")
            .setItems(labels) { _, which -> showAppOptions(apps[which]) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun updateClock() {
        if (::dateTime.isInitialized) {
            dateTime.text = SimpleDateFormat("EEE, MMM d     h:mm a", Locale.getDefault()).format(Date())
        }
    }

    private fun fetchWeather() {
        thread(name = "home-weather") {
            try {
                val url = URL("https://api.open-meteo.com/v1/forecast?latitude=40.5992&longitude=-77.5714&current=temperature_2m,weather_code&temperature_unit=fahrenheit")
                val connection = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 7000; readTimeout = 7000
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
                    51, 53, 55, 61, 63, 65, 80, 81, 82 -> "Rain"
                    56, 57, 66, 67 -> "Freezing rain"
                    71, 73, 75, 77, 85, 86 -> "Snow"
                    95, 96, 99 -> "Storms"
                    else -> "Current weather"
                }
                runOnUiThread { if (!isFinishing) weather.text = "$temp°F  •  $condition\nLewistown, PA" }
            } catch (_: Exception) {
                runOnUiThread { if (!isFinishing) weather.text = "Weather unavailable\nLewistown, PA" }
            }
        }
    }

    private inner class SeasonalWallpaper : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val month = Calendar.getInstance().get(Calendar.MONTH)
        override fun draw(canvas: Canvas) {
            val w = bounds.width().toFloat(); val h = bounds.height().toFloat()
            val palette = when (month) {
                Calendar.DECEMBER, Calendar.JANUARY, Calendar.FEBRUARY -> intArrayOf(Color.rgb(5, 12, 39), Color.rgb(23, 31, 79), Color.rgb(9, 7, 31))
                Calendar.MARCH, Calendar.APRIL, Calendar.MAY -> intArrayOf(Color.rgb(23, 13, 57), Color.rgb(91, 48, 104), Color.rgb(14, 12, 43))
                Calendar.JUNE, Calendar.JULY, Calendar.AUGUST -> intArrayOf(Color.rgb(9, 16, 57), Color.rgb(93, 37, 106), Color.rgb(17, 8, 42))
                else -> intArrayOf(Color.rgb(37, 13, 47), Color.rgb(113, 43, 57), Color.rgb(17, 8, 35))
            }
            paint.shader = android.graphics.LinearGradient(0f, 0f, w, h, palette, null, android.graphics.Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w, h, paint); paint.shader = null
            paint.color = if (month in Calendar.JUNE..Calendar.AUGUST) Color.argb(105, 255, 137, 201) else Color.argb(95, 174, 177, 255)
            canvas.drawCircle(w * .79f, h * .37f, h * .16f, paint)
            paint.color = Color.argb(95, 11, 9, 45)
            val hill = Path().apply {
                moveTo(0f, h*.70f); cubicTo(w*.24f,h*.51f,w*.38f,h*.80f,w*.57f,h*.66f)
                cubicTo(w*.76f,h*.52f,w*.86f,h*.72f,w,h*.61f); lineTo(w,h); lineTo(0f,h); close()
            }
            canvas.drawPath(hill, paint)
            paint.color = Color.argb(175, 8, 7, 30)
            val skyline = Path().apply {
                moveTo(0f,h*.83f)
                val widths = floatArrayOf(.07f,.12f,.18f,.24f,.31f,.39f,.46f,.54f,.62f,.70f,.77f,.85f,.93f,1f)
                val tops = floatArrayOf(.69f,.75f,.66f,.72f,.61f,.70f,.64f,.73f,.62f,.69f,.59f,.71f,.65f,.72f)
                for (i in widths.indices) {
                    lineTo(w*widths[i],h*tops[i]); lineTo(w*widths[i]+w*.035f,h*tops[i]); lineTo(w*widths[i]+w*.035f,h*.86f)
                }
                lineTo(w,h); lineTo(0f,h); close()
            }
            canvas.drawPath(skyline, paint)
            for (i in 0 until 42) {
                val x = ((i * 97 + 31) % 997) / 997f * w
                val y = ((i * 173 + 59) % 991) / 991f * h
                paint.color = when (month) {
                    Calendar.DECEMBER, Calendar.JANUARY, Calendar.FEBRUARY -> Color.argb(150, 230, 242, 255)
                    Calendar.MARCH, Calendar.APRIL, Calendar.MAY -> Color.argb(155, 255, 183, 221)
                    Calendar.JUNE, Calendar.JULY, Calendar.AUGUST -> Color.argb(145, 255, 221, 135)
                    else -> Color.argb(155, 255, 147, 83)
                }
                canvas.drawCircle(x, y, if (i % 4 == 0) 3.5f else 1.8f, paint)
            }
            paint.shader = android.graphics.LinearGradient(0f,h*.52f,0f,h,intArrayOf(Color.TRANSPARENT,Color.argb(175,4,3,24)),null,android.graphics.Shader.TileMode.CLAMP)
            canvas.drawRect(0f,h*.52f,w,h,paint); paint.shader = null
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
        @Suppress("DEPRECATION")
        override fun getOpacity(): Int = android.graphics.PixelFormat.OPAQUE
    }

    private fun panelBackground() = GradientDrawable().apply {
        setColor(Color.argb(185, 12, 10, 48)); setStroke(dp(2), Color.rgb(36, 190, 255)); cornerRadius = dp(14).toFloat()
    }

    private fun tileBackground(focused: Boolean) = GradientDrawable().apply {
        setColor(if (focused) Color.rgb(67, 15, 125) else Color.argb(190, 10, 9, 39))
        setStroke(dp(if (focused) 3 else 1), if (focused) Color.rgb(48, 225, 255) else Color.rgb(103, 49, 190))
        cornerRadius = dp(13).toFloat()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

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
