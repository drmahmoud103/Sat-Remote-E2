package com.example.satremote

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.ConsumerIrManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import org.json.JSONObject

class Key(val id: String, val label: String, val code: Long, val color: String?)
class Cell(val k: String?, val s: String, val t: String?)
class Layout(val name: String, val keys: List<Key>, val rows: List<List<Cell>>?)
class Receiver(val name: String, val layoutIds: List<Int>, val category: String = "RECEIVERS")

class MainActivity : Activity() {
    private enum class ScreenMode { CATEGORIES, CATEGORY_LIST, REMOTE }

    private var ir: ConsumerIrManager? = null
    private val layouts = ArrayList<Layout>()
    private val receivers = ArrayList<Receiver>()
    private lateinit var holder: LinearLayout
    private var flipOn = false
    private var currentLayout: Layout? = null
    private lateinit var led: View
    private var ledBlue = false
    private val ledOff = Runnable { setLed(false) }
    private val prefs by lazy { getSharedPreferences("prefs", Context.MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())
    private var repeater: Runnable? = null
    private val codes = HashMap<String, Long>()
    private var currentReceiver = 0

    private val categories = listOf("TV", "LED", "RECEIVERS")
    private var selectedCategory: String? = null
    private var screenMode = ScreenMode.CATEGORIES

    private val bgBlack = Color.parseColor("#000000")
    private val cardDark = Color.parseColor("#1C1C1C")
    private val textWhite = Color.parseColor("#FFFFFF")
    private val textMuted = Color.parseColor("#B0B0B0")

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ir = getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager
        loadData()
        ledBlue = prefs.getBoolean("led_blue", false)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
                goBack()
            }
        }
        showCategories()
    }

    private fun goBack() {
        stopRepeat()
        when (screenMode) {
            ScreenMode.REMOTE -> {
                val cat = selectedCategory
                if (cat != null) showCategoryList(cat) else showCategories()
            }
            ScreenMode.CATEGORY_LIST -> showCategories()
            ScreenMode.CATEGORIES -> finish()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (Build.VERSION.SDK_INT < 33 && keyCode == KeyEvent.KEYCODE_BACK) {
            goBack()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onPause() {
        super.onPause()
        stopRepeat()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopRepeat()
        handler.removeCallbacks(ledOff)
    }

    private fun roundBg(colorHex: String, radiusDp: Int): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(Color.parseColor(colorHex))
        d.cornerRadius = dp(radiusDp).toFloat()
        return d
    }

    private fun roundBgColor(colorInt: Int, radiusDp: Int): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(colorInt)
        d.cornerRadius = dp(radiusDp).toFloat()
        return d
    }

    private fun setScreen(scroll: ScrollView, withLed: Boolean) {
        scroll.clipToPadding = false
        val frame = FrameLayout(this)
        frame.setBackgroundColor(bgBlack)
        frame.addView(
            scroll,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        var ledLp: FrameLayout.LayoutParams? = null
        if (withLed) {
            led = View(this)
            led.contentDescription = "Signal light (tap to switch red or blue)"
            val lp = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP or Gravity.END)
            lp.topMargin = dp(10)
            lp.marginEnd = dp(14)
            frame.addView(led, lp)
            ledLp = lp
            setLed(false)
            led.setOnClickListener {
                ledBlue = !ledBlue
                prefs.edit().putBoolean("led_blue", ledBlue).apply()
                flashLed()
            }
        }
        frame.setOnApplyWindowInsetsListener { _, insets ->
            scroll.setPadding(
                insets.systemWindowInsetLeft,
                insets.systemWindowInsetTop,
                insets.systemWindowInsetRight,
                insets.systemWindowInsetBottom
            )
            val l = ledLp
            if (l != null) {
                l.topMargin = insets.systemWindowInsetTop + dp(10)
                l.marginEnd = insets.systemWindowInsetRight + dp(14)
                led.layoutParams = l
            }
            insets
        }
        setContentView(frame)
    }

    private fun showCategories() {
        screenMode = ScreenMode.CATEGORIES
        selectedCategory = null
        stopRepeat()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(bgBlack)
        root.setPadding(dp(16), dp(18), dp(16), dp(18))

        val title = TextView(this)
        title.text = "Al-Adel Remote"
        title.textSize = 24f
        title.setTypeface(null, Typeface.BOLD)
        title.setTextColor(textWhite)
        root.addView(title)

        val sub = TextView(this)
        val irStatus = if (ir?.hasIrEmitter() == true) "IR blaster ready" else "No IR blaster found on this phone"
        sub.text = "$irStatus\nChoose a category: TV, LED, or RECEIVERS."
        sub.setTextColor(textMuted)
        sub.textSize = 13f
        sub.setPadding(0, dp(6), 0, dp(16))
        root.addView(sub)

        for (cat in categories) {
            val count = receivers.count { it.category.equals(cat, ignoreCase = true) }
            val b = Button(this)
            b.text = "$cat  ($count)"
            b.isAllCaps = false
            b.textSize = 18f
            b.setTypeface(null, Typeface.BOLD)
            b.setTextColor(textWhite)
            b.background = roundBgColor(cardDark, 16)
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(72))
            lp.setMargins(0, dp(7), 0, dp(7))
            root.addView(b, lp)
            b.setOnClickListener { showCategoryList(cat) }
        }

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(bgBlack)
        scroll.addView(root)
        setScreen(scroll, false)
    }

    private fun showCategoryList(category: String) {
        screenMode = ScreenMode.CATEGORY_LIST
        selectedCategory = category
        stopRepeat()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(bgBlack)
        root.setPadding(dp(16), dp(16), dp(16), dp(18))

        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(0, 0, 0, dp(12))

        val backBtn = Button(this)
        backBtn.text = "← Back"
        backBtn.isAllCaps = false
        backBtn.textSize = 14f
        backBtn.setTextColor(textWhite)
        backBtn.background = roundBgColor(cardDark, 10)
        backBtn.setPadding(dp(12), dp(6), dp(12), dp(6))
        backBtn.setOnClickListener { showCategories() }
        header.addView(backBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(42)))

        val title = TextView(this)
        title.text = "   $category"
        title.textSize = 22f
        title.setTypeface(null, Typeface.BOLD)
        title.setTextColor(textWhite)
        header.addView(title)
        root.addView(header)

        val filtered = receivers.indices.filter { receivers[it].category.equals(category, ignoreCase = true) }

        if (filtered.isEmpty()) {
            val empty = TextView(this)
            empty.text = "No remotes in $category yet."
            empty.setTextColor(textMuted)
            empty.textSize = 15f
            empty.setPadding(0, dp(24), 0, 0)
            root.addView(empty)
        } else {
            for (idx in filtered) {
                val b = Button(this)
                b.text = receivers[idx].name
                b.isAllCaps = false
                b.textSize = 16f
                b.setTextColor(textWhite)
                b.background = roundBgColor(cardDark, 14)
                val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56))
                lp.setMargins(0, dp(5), 0, dp(5))
                root.addView(b, lp)
                b.setOnClickListener { openRemote(idx) }
            }
        }

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(bgBlack)
        scroll.addView(root)
        setScreen(scroll, false)
    }

    private fun openRemote(i: Int) {
        if (i !in receivers.indices || layouts.isEmpty()) return
        screenMode = ScreenMode.REMOTE
        currentReceiver = i
        val r = receivers[i]
        val layoutIdx = r.layoutIds.firstOrNull() ?: 0
        val layout = layouts.getOrElse(layoutIdx) { layouts[0] }
        currentLayout = layout
        flipOn = prefs.getBoolean("flip_" + r.name, false)
        stopRepeat()

        holder = LinearLayout(this)
        holder.orientation = LinearLayout.VERTICAL
        val frame = FrameLayout(this)
        frame.setBackgroundColor(bgBlack)
        frame.addView(
            holder,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        led = View(this)
        led.contentDescription = "Signal light (tap: red or blue, long press: settings)"
        val ledLp = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        ledLp.topMargin = dp(14)
        frame.addView(led, ledLp)
        setLed(false)
        led.setOnClickListener {
            ledBlue = !ledBlue
            prefs.edit().putBoolean("led_blue", ledBlue).apply()
            flashLed()
        }
        led.setOnLongClickListener {
            showSettings()
            true
        }
        frame.setOnApplyWindowInsetsListener { _, insets ->
            holder.setPadding(
                insets.systemWindowInsetLeft + dp(6),
                insets.systemWindowInsetTop + dp(4),
                insets.systemWindowInsetRight + dp(6),
                insets.systemWindowInsetBottom + dp(6)
            )
            ledLp.topMargin = insets.systemWindowInsetTop + dp(8)
            led.layoutParams = ledLp
            insets
        }
        setContentView(frame)

        when {
            layout.name.startsWith("Octagon SF8008") -> buildOctagon(layout)
            layout.name.startsWith("HY-57L0") || layout.name.startsWith("57LO") -> build57Lo(layout)
            layout.rows != null -> buildRows(layout)
            else -> buildGrid(layout)
        }
    }

    private fun showSettings() {
        val r = receivers.getOrNull(currentReceiver) ?: return
        val lay = currentLayout ?: return
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(12), dp(20), dp(4))
        val cb = CheckBox(this)
        cb.text = "Flip bit order (use only if keys do nothing)"
        cb.isChecked = flipOn
        cb.setOnCheckedChangeListener { _, c ->
            flipOn = c
            prefs.edit().putBoolean("flip_" + r.name, c).apply()
        }
        box.addView(cb)
        val status = TextView(this)
        status.setPadding(0, dp(8), 0, 0)
        val test = Button(this)
        test.text = "Test: send Power"
        test.isAllCaps = false
        test.setOnClickListener {
            val power = lay.keys.firstOrNull { it.label.equals("Power", ignoreCase = true) } ?: lay.keys.firstOrNull()
            if (power != null) {
                send(power.code)
                status.text = "Sent Power, flip bit order " + (if (flipOn) "ON" else "off") +
                    ". If the receiver did not react, change the box above and test again."
            }
        }
        box.addView(test)
        box.addView(status)
        AlertDialog.Builder(this)
            .setTitle(r.name + " settings")
            .setView(box)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun buildGrid(layout: Layout) {
        val colorMap = mapOf(
            "Red" to "#E53935",
            "Green" to "#43A047",
            "Yellow" to "#FDD835",
            "Blue" to "#1E88E5"
        )
        val grid = GridLayout(this)
        grid.columnCount = 4
        for (k in layout.keys) {
            val b = Button(this)
            b.text = k.label
            b.isAllCaps = false
            b.textSize = 12f
            b.minWidth = 0
            b.minimumWidth = 0
            b.setOnClickListener { send(k.code) }
            val col = k.color
            val hex = if (col != null) colorMap[col] else if (k.label.equals("Power", ignoreCase = true)) "#8E24AA" else null
            if (hex != null) {
                b.background = roundBg(hex, 10)
                b.setTextColor(Color.parseColor(if (col == "Yellow") "#111111" else "#FFFFFF"))
                if (k.label.isEmpty() && col != null) b.contentDescription = col
            }
            val lp = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED, 1f),
                GridLayout.spec(GridLayout.UNDEFINED, 1f)
            )
            lp.width = 0
            lp.setMargins(dp(3), dp(3), dp(3), dp(3))
            grid.addView(b, lp)
        }
        holder.addView(grid, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    private fun attachRepeat(b: Button, code: Long) {
        b.setOnTouchListener { v, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    send(code)
                    stopRepeat()
                    val r = object : Runnable {
                        override fun run() {
                            send(code)
                            handler.postDelayed(this, 160)
                        }
                    }
                    repeater = r
                    handler.postDelayed(r, 500)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    stopRepeat()
                }
            }
            true
        }
    }

    private fun buildRows(layout: Layout) {
        val byId = HashMap<String, Key>()
        for (k in layout.keys) byId[k.id] = k
        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        body.setPadding(dp(8), dp(34), dp(8), dp(10))
        body.background = roundBg("#1B1B1B", 28)
        for (r in layout.rows ?: emptyList()) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            for (c in r) {
                val kid = c.k
                val key = if (kid != null) byId[kid] else null
                if (key == null) {
                    row.addView(View(this), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
                    continue
                }
                val text = c.t ?: key.label
                val (bg, fg) = when (c.s) {
                    "p" -> "#8E24AA" to "#FFFFFF"
                    "r" -> "#E53935" to "#FFFFFF"
                    "g" -> "#43A047" to "#FFFFFF"
                    "y" -> "#FDD835" to "#111111"
                    "b" -> "#1E88E5" to "#FFFFFF"
                    "d" -> "#A9A9A9" to "#111111"
                    "w" -> "#E0E0E0" to "#111111"
                    else -> "#2E2E2E" to "#FFFFFF"
                }
                val b = Button(this)
                b.text = text
                b.isAllCaps = false
                b.setTextColor(Color.parseColor(fg))
                b.textSize = if (text.length > 6) 10f else 13f
                b.minWidth = 0
                b.minHeight = 0
                b.minimumWidth = 0
                b.minimumHeight = 0
                b.setPadding(dp(2), 0, dp(2), 0)
                b.maxLines = 1
                b.background = roundBg(bg, if (c.s == "d" || c.s == "o") 24 else 10)
                val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                lp.setMargins(dp(3), dp(3), dp(3), dp(3))
                row.addView(b, lp)
                val code = key.code
                if (c.s == "a") attachRepeat(b, code) else b.setOnClickListener { send(code) }
            }
            val hasOk = r.any { it.s == "o" }
            body.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, if (hasOk) 1.4f else 1f))
        }
        holder.addView(body, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
    }

    private fun stopRepeat() {
        repeater?.let { handler.removeCallbacks(it) }
        repeater = null
    }

    private fun row(parent: LinearLayout, weight: Float): LinearLayout {
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL
        parent.addView(r, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, weight))
        return r
    }

    private fun column(parent: LinearLayout, weight: Float): LinearLayout {
        val c = LinearLayout(this)
        c.orientation = LinearLayout.VERTICAL
        parent.addView(c, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, weight))
        return c
    }

    private fun gap(parent: LinearLayout, weight: Float) {
        parent.addView(View(this), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, weight))
    }

    private fun key(
        parent: LinearLayout,
        id: String,
        text: String,
        bg: String,
        fg: String,
        pill: Boolean,
        w: Float,
        size: Float = 14f,
        repeat: Boolean = false
    ) {
        val code = codes[id] ?: return
        val b = Button(this)
        b.text = text
        b.isAllCaps = false
        b.setTextColor(Color.parseColor(fg))
        b.textSize = size
        b.minWidth = 0
        b.minHeight = 0
        b.minimumWidth = 0
        b.minimumHeight = 0
        b.setPadding(dp(2), 0, dp(2), 0)
        b.maxLines = 1
        b.background = roundBg(bg, if (pill) 24 else 10)
        val lp = if (parent.orientation == LinearLayout.VERTICAL)
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, w)
        else
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, w)
        lp.setMargins(dp(3), dp(3), dp(3), dp(3))
        parent.addView(b, lp)
        if (repeat) attachRepeat(b, code) else b.setOnClickListener { send(code) }
    }

    private fun build57Lo(layout: Layout) {
        codes.clear()
        for (k in layout.keys) codes[k.id] = k.code

        val surf = "#2E2E2E"
        val blueBtn = "#2E6BE6"
        val redBtn = "#E53935"
        val white = "#FFFFFF"

        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        body.setPadding(dp(10), dp(36), dp(10), dp(12))
        body.background = roundBg("#181818", 28)

        val top = row(body, 0.95f)
        key(top, "K_MUTE", "MUTE", surf, white, false, 1f, 11f)
        key(top, "K_CCD", "AUDIO", surf, white, false, 1f, 11f)
        key(top, "K_DISP", "DISP", surf, white, false, 1f, 11f)
        key(top, "K_POWER", "POWER", redBtn, white, true, 1f, 12f)

        val r2 = row(body, 1f)
        for (id in listOf("K_1", "K_2", "K_3", "K_4")) {
            key(r2, id, id.removePrefix("K_"), surf, white, false, 1f, 15f)
        }

        val r3 = row(body, 1f)
        for (id in listOf("K_5", "K_6", "K_7", "K_8")) {
            key(r3, id, id.removePrefix("K_"), surf, white, false, 1f, 15f)
        }

        val r4 = row(body, 1f)
        key(r4, "K_DASH", "-/--", surf, white, false, 1f, 12f)
        key(r4, "K_9", "9", surf, white, false, 1f, 15f)
        key(r4, "K_0", "0", surf, white, false, 1f, 15f)
        key(r4, "K_AV_TV", "AV/TV", surf, white, false, 1f, 11f)

        val dpad = LinearLayout(this)
        dpad.orientation = LinearLayout.HORIZONTAL
        dpad.gravity = Gravity.CENTER_VERTICAL
        body.addView(dpad, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 2.4f))

        val leftBox = LinearLayout(this)
        leftBox.orientation = LinearLayout.VERTICAL
        leftBox.gravity = Gravity.CENTER
        dpad.addView(leftBox, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        key(leftBox, "K_VOL_DOWN", "V--", blueBtn, white, true, 0.65f, 13f, true)

        val midBox = LinearLayout(this)
        midBox.orientation = LinearLayout.VERTICAL
        midBox.gravity = Gravity.CENTER
        dpad.addView(midBox, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1.3f))
        key(midBox, "K_CH_UP", "P+", blueBtn, white, true, 1f, 14f, true)
        key(midBox, "K_CH_DOWN", "P-", blueBtn, white, true, 1f, 14f, true)

        val rightBox = LinearLayout(this)
        rightBox.orientation = LinearLayout.VERTICAL
        rightBox.gravity = Gravity.CENTER
        dpad.addView(rightBox, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        key(rightBox, "K_VOL_UP", "V+", blueBtn, white, true, 0.65f, 13f, true)

        val b1 = row(body, 0.95f)
        key(b1, "K_MENU", "MENU", surf, white, false, 1f, 11f)
        key(b1, "K_RECALL", "RECALL", surf, white, false, 1f, 10f)
        key(b1, "K_SYS", "SYS", surf, white, false, 1f, 11f)
        key(b1, "K_VOL_UP", "V+", surf, white, false, 1f, 11f, true)

        val b2 = row(body, 0.95f)
        key(b2, "K_SLEEP", "SLEEP", surf, white, false, 1f, 10f)
        key(b2, "K_ZOOM", "ZOOM", surf, white, false, 1f, 11f)
        key(b2, "K_PP", "P.P", surf, white, false, 1f, 11f)
        key(b2, "K_VOL_DOWN", "V-", surf, white, false, 1f, 11f, true)

        val brand = TextView(this)
        brand.text = "57LO"
        brand.setTextColor(Color.parseColor("#E0E0E0"))
        brand.textSize = 15f
        brand.setTypeface(null, Typeface.BOLD)
        brand.gravity = Gravity.CENTER
        body.addView(brand, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 0.7f))

        holder.addView(body, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
    }

    private fun buildOctagon(layout: Layout) {
        codes.clear()
        for (k in layout.keys) codes[k.id] = k.code
        val red = "#E53935"; val green = "#43A047"; val yellow = "#FDD835"; val blue = "#1E88E5"; val powerColor = "#8E24AA"
        val digit = "#A9A9A9"; val dark = "#2E2E2E"; val light = "#C9C9C9"
        val white = "#FFFFFF"; val black = "#111111"

        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        body.setPadding(dp(8), dp(34), dp(8), dp(10))
        body.background = roundBg("#1B1B1B", 32)

        val pw = row(body, 1f)
        gap(pw, 1.1f); key(pw, "K_POWER", "Power", powerColor, white, true, 0.8f, 12f); gap(pw, 1.1f)

        val nums = listOf(listOf("K_1", "K_2", "K_3"), listOf("K_4", "K_5", "K_6"), listOf("K_7", "K_8", "K_9"))
        for (r in nums) {
            val rw = row(body, 1f)
            gap(rw, 0.35f)
            for (id in r) key(rw, id, id.removePrefix("K_"), digit, black, true, 1f, 18f)
            gap(rw, 0.35f)
        }
        val last = row(body, 1f)
        gap(last, 0.35f)
        key(last, "K_PREVIOUS", "<", digit, black, true, 1f, 18f)
        key(last, "K_0", "0", digit, black, true, 1f, 18f)
        key(last, "K_NEXT", ">", digit, black, true, 1f, 18f)
        gap(last, 0.35f)

        val f = row(body, 0.8f)
        for (n in 1..4) key(f, "K_F$n", "F$n", dark, white, false, 1f)

        val m = row(body, 0.8f)
        key(m, "K_MUTE", "Mute", dark, white, false, 1f, 12f)
        key(m, "K_MODE", "Resolution", dark, white, false, 1f, 10f)
        key(m, "K_HELP", "Help", dark, white, false, 1f, 12f)
        key(m, "K_OPTION", "Magic", dark, white, false, 1f, 12f)

        val r1 = row(body, 0.9f)
        key(r1, "K_MENU", "Menu", dark, white, true, 0.9f, 11f)
        key(r1, "K_UP", "▲", dark, white, false, 1.4f, 16f, true)
        key(r1, "K_EXIT", "Exit", dark, white, true, 0.9f, 11f)
        val r2 = row(body, 1.3f)
        key(r2, "K_LEFT", "◀", dark, white, false, 0.9f, 16f, true)
        key(r2, "K_OK", "OK", dark, white, true, 1.4f, 18f)
        key(r2, "K_RIGHT", "▶", dark, white, false, 0.9f, 16f, true)
        val r3 = row(body, 0.9f)
        key(r3, "K_INFO", "Info", dark, white, true, 0.9f, 11f)
        key(r3, "K_DOWN", "▼", dark, white, false, 1.4f, 16f, true)
        key(r3, "K_BACK", "Recall", dark, white, true, 0.9f, 10f)

        val vc = row(body, 2.1f)
        val cv = column(vc, 1f)
        key(cv, "K_VOLUMEUP", "Vol +", light, black, false, 1f, 12f, true)
        key(cv, "K_VOLUMEDOWN", "Vol -", light, black, false, 1f, 12f, true)
        val cm = column(vc, 1.3f)
        key(cm, "K_VIDEO", "Playlist", dark, white, false, 1f, 12f)
        key(cm, "K_EPG", "EPG", dark, white, false, 1f, 12f)
        val cc = column(vc, 1f)
        key(cc, "K_CHANNELUP", "Ch ▲", light, black, false, 1f, 12f, true)
        key(cc, "K_CHANNELDOWN", "Ch ▼", light, black, false, 1f, 12f, true)

        val col = row(body, 0.7f)
        key(col, "K_RED", "", red, white, false, 1f)
        key(col, "K_GREEN", "", green, white, false, 1f)
        key(col, "K_YELLOW", "", yellow, black, false, 1f)
        key(col, "K_BLUE", "", blue, white, false, 1f)

        val t1 = row(body, 0.8f)
        key(t1, "K_REWIND", "◀◀", dark, white, false, 1f)
        key(t1, "K_PLAY", "▶", dark, white, false, 1f)
        key(t1, "K_PAUSE", "❚❚", dark, white, false, 1f)
        key(t1, "K_FASTFORWARD", "▶▶", dark, white, false, 1f)

        val t2 = row(body, 0.8f)
        key(t2, "K_AUDIO", "Audio", dark, white, false, 1f, 12f)
        key(t2, "K_STOP", "■", dark, white, false, 1f)
        key(t2, "K_RECORD", "●", dark, "#E53935", false, 1f)
        key(t2, "K_PLAYER", "Context", dark, white, false, 1f, 12f)

        val t3 = row(body, 0.8f)
        key(t3, "K_TEXT", "TXT", dark, white, false, 1f, 12f)
        key(t3, "K_SUBTITLE", "SUBT", dark, white, false, 1f, 12f)
        key(t3, "K_TV", "TV/Radio", dark, white, false, 1f, 10f)
        key(t3, "K_FAVORITES", "FAV", dark, white, false, 1f, 12f)

        val brand = TextView(this)
        brand.text = "OCTAGON  SF8008"
        brand.setTextColor(Color.parseColor("#DDDDDD"))
        brand.textSize = 14f
        brand.gravity = Gravity.CENTER
        body.addView(brand, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 0.6f))

        holder.addView(body, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
    }

    private fun setLed(on: Boolean) {
        val d = GradientDrawable()
        d.shape = GradientDrawable.OVAL
        d.setColor(Color.parseColor(if (!on) "#555555" else if (ledBlue) "#2979FF" else "#FF1744"))
        if (on) d.setStroke(dp(3), Color.parseColor(if (ledBlue) "#82B1FF" else "#FF8A80"))
        led.background = d
    }

    private fun flashLed() {
        setLed(true)
        handler.removeCallbacks(ledOff)
        handler.postDelayed(ledOff, 180)
    }

    private fun vibrateIr() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.decorView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            } else {
                @Suppress("DEPRECATION")
                window.decorView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            }
        } catch (_: Throwable) {
        }
    }

    private fun send(code: Long) {
        flashLed()
        vibrateIr()
        val irm = ir
        if (irm == null || !irm.hasIrEmitter()) {
            Toast.makeText(this, "No IR blaster found", Toast.LENGTH_SHORT).show()
            return
        }
        val bytes = intArrayOf(
            ((code shr 24) and 0xFF).toInt(),
            ((code shr 16) and 0xFF).toInt(),
            ((code shr 8) and 0xFF).toInt(),
            (code and 0xFF).toInt()
        )
        val p = ArrayList<Int>(70)
        p.add(9000); p.add(4500)
        for (b in bytes) {
            for (i in 0 until 8) {
                val bit = if (flipOn) (b shr i) and 1 else (b shr (7 - i)) and 1
                p.add(560)
                p.add(if (bit == 1) 1690 else 560)
            }
        }
        p.add(560); p.add(40000)
        irm.transmit(38000, p.toIntArray())
    }

    private fun loadData() {
        layouts.clear()
        receivers.clear()
        try {
            val raw = assets.open("remotes.json").bufferedReader().use { it.readText() }
            val json = JSONObject(raw)
            val ls = json.optJSONArray("layouts")
            if (ls != null) {
                for (i in 0 until ls.length()) {
                    val o = ls.optJSONObject(i) ?: continue
                    val ks = o.optJSONArray("keys")
                    val keys = ArrayList<Key>()
                    if (ks != null) {
                        for (j in 0 until ks.length()) {
                            val k = ks.optJSONObject(j) ?: continue
                            keys.add(
                                Key(
                                    k.optString("id", "K_$j"),
                                    k.optString("label", ""),
                                    k.optLong("code", 0L),
                                    if (k.has("color") && !k.isNull("color")) k.optString("color") else null
                                )
                            )
                        }
                    }
                    var rows: ArrayList<List<Cell>>? = null
                    if (o.has("rows") && !o.isNull("rows")) {
                        rows = ArrayList()
                        val rs0 = o.getJSONArray("rows")
                        for (a in 0 until rs0.length()) {
                            val ra = rs0.optJSONArray(a) ?: continue
                            val cells = ArrayList<Cell>()
                            for (bI in 0 until ra.length()) {
                                val c = ra.optJSONObject(bI) ?: continue
                                cells.add(
                                    Cell(
                                        if (c.isNull("k")) null else c.optString("k"),
                                        c.optString("s", "n"),
                                        if (c.has("t") && !c.isNull("t")) c.optString("t") else null
                                    )
                                )
                            }
                            rows.add(cells)
                        }
                    }
                    layouts.add(Layout(o.optString("name", "Layout $i"), keys, rows))
                }
            }
            val rs = json.optJSONArray("receivers")
            if (rs != null) {
                for (i in 0 until rs.length()) {
                    val o = rs.optJSONObject(i) ?: continue
                    val ids = o.optJSONArray("layouts")
                    val mappedIds = if (ids != null && ids.length() > 0) {
                        (0 until ids.length()).map { idx -> ids.optInt(idx, 0) }
                    } else {
                        listOf(0)
                    }
                    val cat = if (o.has("category") && !o.isNull("category")) {
                        o.optString("category", "RECEIVERS")
                    } else {
                        "RECEIVERS"
                    }
                    receivers.add(Receiver(o.optString("name", "Remote $i"), mappedIds, cat))
                }
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Error loading remotes.json: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}
