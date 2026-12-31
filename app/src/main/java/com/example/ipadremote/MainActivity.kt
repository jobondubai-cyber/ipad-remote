@file:SuppressLint("MissingPermission")

package com.example.ipadremote

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.*
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.view.*
import android.widget.*
import kotlin.math.abs

class MainActivity : Activity() {
    private var hid: BluetoothHidDevice? = null
    private var host: BluetoothDevice? = null
    private var buttons = 0
    private var sticky = 0
    private var held = 0
    private val down = mutableListOf<Int>()
    private val mods = mutableListOf<Pair<TextView, Int>>()
    private lateinit var status: TextView
    private val adapter get() = getSystemService(BluetoothManager::class.java).adapter

    private val descriptor = ("05010906A1018501050719E029E7150025017501950881029501750881019506750815002565050719002965" +
        "8100C005010902A10185020901A10005091901290315002501950375018102950175058101" +
        "05010930093109381581257F750895038106C0C0")
        .chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        build()
        if (Build.VERSION.SDK_INT >= 31) requestPermissions(
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE), 1
        ) else start()
    }

    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) {
        if (r.isNotEmpty() && r.all { it == 0 }) start() else status.text = "Bluetooth permission din"
    }

    private fun start() {
        if (adapter?.isEnabled != true) {
            status.text = "Bluetooth on kore app abar khulun"
            return
        }
        adapter.getProfileProxy(this, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(p: Int, proxy: BluetoothProfile) {
                hid = proxy as BluetoothHidDevice
                register()
            }
            override fun onServiceDisconnected(p: Int) { hid = null }
        }, BluetoothProfile.HID_DEVICE)
    }

    private fun register() {
        val sdp = BluetoothHidDeviceAppSdpSettings(
            "iPad Remote", "Keyboard and mouse", "Me",
            BluetoothHidDevice.SUBCLASS1_COMBO, descriptor
        )
        hid?.registerApp(sdp, null, null, mainExecutor, callback)
    }

    override fun onResume() {
        super.onResume()
        register()
    }

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(d: BluetoothDevice?, ok: Boolean) {
            status.text = if (ok) "Ready" else "Register hoyni"
        }
        override fun onConnectionStateChanged(d: BluetoothDevice, s: Int) {
            if (s == BluetoothProfile.STATE_CONNECTED) {
                host = d
                status.text = "Connected: ${d.name}"
            } else if (s == BluetoothProfile.STATE_DISCONNECTED) {
                host = null
                status.text = "Disconnected"
            }
        }
        override fun onGetReport(d: BluetoothDevice, type: Byte, id: Byte, size: Int) {
            hid?.replyReport(d, type, id, ByteArray(if (id.toInt() == 2) 4 else 8))
        }
        override fun onSetReport(d: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) {
            hid?.reportError(d, BluetoothHidDevice.ERROR_RSP_SUCCESS)
        }
    }

    private fun connect() {
        val list = adapter?.bondedDevices?.toList() ?: return
        AlertDialog.Builder(this).setTitle("iPad select korun")
            .setItems(list.map { it.name ?: it.address }.toTypedArray()) { _, i -> hid?.connect(list[i]) }
            .show()
    }

    private fun mouse(dx: Int, dy: Int, wheel: Int = 0) {
        val h = host ?: return
        val ok = hid?.sendReport(h, 2, byteArrayOf(buttons.toByte(), dx.coerceIn(-127, 127).toByte(),
            dy.coerceIn(-127, 127).toByte(), wheel.coerceIn(-127, 127).toByte()))
        if (ok != true) status.text = "Mouse send fail"
    }

    private fun keys() {
        val h = host ?: return
        val r = ByteArray(8)
        r[0] = (sticky or held).toByte()
        down.take(6).forEachIndexed { i, c -> r[i + 2] = c.toByte() }
        hid?.sendReport(h, 1, r)
    }

    private fun buzz() {
        getSystemService(Vibrator::class.java)
            .vibrate(VibrationEffect.createOneShot(25, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    private fun paint(v: View, on: Boolean) {
        v.background = GradientDrawable().apply {
            setColor(if (on) 0xFF00A8E8.toInt() else 0xFF3A3A3C.toInt())
            cornerRadius = 14f
            setStroke(3, Color.BLACK)
        }
    }

    private fun cap(label: String, press: (Boolean) -> Unit) = TextView(this).apply {
        text = label
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        paint(this, false)
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { paint(v, true); buzz(); press(true) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { paint(v, false); press(false) }
            }
            true
        }
    }

    private fun k(label: String, code: Int, w: Float = 1f): Pair<View, Float> = cap(label) { on ->
        if (on) {
            down.add(code)
            keys()
        } else {
            down.remove(code)
            keys()
            if (sticky != 0) {
                sticky = 0
                keys()
                mods.forEach { paint(it.first, false) }
            }
        }
    } to w

    private fun mod(label: String, bit: Int, w: Float = 1.3f): Pair<View, Float> {
        var was = false
        val v = cap(label) {}
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    was = sticky and bit != 0
                    held = held or bit
                    buzz()
                    keys()
                    paint(v, true)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    held = held and bit.inv()
                    sticky = if (was) sticky and bit.inv() else sticky or bit
                    keys()
                    mods.forEach { paint(it.first, sticky and it.second != 0) }
                }
            }
            true
        }
        mods.add(v to bit)
        return v to w
    }

    private fun letters(s: String) = s.map { k(it.uppercase(), it - 'a' + 4) }

    private fun row(list: List<Pair<View, Float>>) = LinearLayout(this).apply {
        list.forEach { (v, w) -> addView(v, LinearLayout.LayoutParams(0, -1, w)) }
    }

    private fun column(rows: List<View>) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        rows.forEach { addView(it, LinearLayout.LayoutParams(-1, 0, 1f)) }
    }

    private fun keyboard(): View {
        val digits = listOf("1 !", "2 @", "3 #", "4 $", "5 %", "6 ^", "7 &", "8 *", "9 (", "0 )")
            .mapIndexed { i, s -> k(s, 30 + i) }
        return column(listOf(
            listOf(k("esc", 41)) + (1..12).map { k("F$it", 57 + it) } + k("del", 76),
            listOf(k("` ~", 53)) + digits + listOf(k("- _", 45), k("= +", 46), k("⌫", 42, 2f)),
            listOf(k("tab", 43, 1.5f)) + letters("qwertyuiop") +
                listOf(k("[ {", 47), k("] }", 48), k("\\ |", 49, 1.5f)),
            listOf(k("caps", 57, 1.8f)) + letters("asdfghjkl") +
                listOf(k("; :", 51), k("' \"", 52), k("return", 40, 2.2f)),
            listOf(mod("shift", 2, 2.3f)) + letters("zxcvbnm") +
                listOf(k(", <", 54), k(". >", 55), k("/ ?", 56), k("↑", 82), mod("shift", 32, 1.7f)),
            listOf(mod("control", 1), mod("option", 4), mod("⌘", 8), k("space", 44, 6f),
                mod("⌘", 128), mod("option", 64), k("←", 80), k("↓", 81), k("→", 79))
        ).map { row(it) })
    }

    inner class Pad : View(this@MainActivity) {
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x9900A8E8.toInt() }
        private val points = mutableListOf<PointF>()
        private var lx = 0f
        private var ly = 0f
        private var rx = 0f
        private var ry = 0f
        private var sc = 0f
        private var travel = 0f
        private var fingers = 1
        private var lastTap = 0L
        private var drag = false

        override fun onDraw(c: Canvas) {
            c.drawColor(0xFF1C1C1E.toInt())
            points.forEach { c.drawCircle(it.x, it.y, 70f, dot) }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val a = e.actionMasked
            points.clear()
            if (a != MotionEvent.ACTION_UP && a != MotionEvent.ACTION_CANCEL) {
                for (i in 0 until e.pointerCount)
                    if (a != MotionEvent.ACTION_POINTER_UP || i != e.actionIndex)
                        points.add(PointF(e.getX(i), e.getY(i)))
            }
            when (a) {
                MotionEvent.ACTION_DOWN -> {
                    travel = 0f
                    fingers = 1
                    drag = e.eventTime - lastTap < 250
                    if (drag) { buttons = 1; buzz(); mouse(0, 0) }
                }
                MotionEvent.ACTION_POINTER_DOWN -> fingers = maxOf(fingers, e.pointerCount)
                MotionEvent.ACTION_MOVE -> {
                    val dx = points[0].x - lx
                    val dy = points[0].y - ly
                    travel += abs(dx) + abs(dy)
                    if (points.size > 1) {
                        sc += dy / 25
                        val s = sc.toInt()
                        sc -= s
                        if (s != 0) mouse(0, 0, s)
                    } else {
                        rx += dx * 1.4f
                        ry += dy * 1.4f
                        val mx = rx.toInt()
                        val my = ry.toInt()
                        rx -= mx
                        ry -= my
                        if (mx != 0 || my != 0) mouse(mx, my)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (drag) { buttons = 0; mouse(0, 0) }
                    if (a == MotionEvent.ACTION_UP && travel < 25 && e.eventTime - e.downTime < 250) {
                        buzz()
                        buttons = if (fingers > 1) 2 else 1
                        mouse(0, 0)
                        buttons = 0
                        mouse(0, 0)
                        lastTap = if (drag || fingers > 1) 0L else e.eventTime
                    }
                }
            }
            if (points.isNotEmpty()) {
                lx = points[0].x
                ly = points[0].y
            }
            invalidate()
            return true
        }
    }

    private fun click(label: String, bit: Int): Pair<View, Float> = cap(label) { on ->
        buttons = if (on) bit else 0
        mouse(0, 0)
    } to 1f

    private fun build() {
        status = TextView(this).apply {
            text = "Starting..."
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        val board = keyboard()
        val pad = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(Pad(), LinearLayout.LayoutParams(-1, 0, 5f))
            addView(row(listOf(click("Left click", 1), click("Right click", 2))),
                LinearLayout.LayoutParams(-1, 0, 1f))
        }
        fun show(trackpad: Boolean) {
            pad.visibility = if (trackpad) View.VISIBLE else View.GONE
            board.visibility = if (trackpad) View.GONE else View.VISIBLE
        }
        val top = row(listOf(
            status to 2f,
            cap("Visible") { if (!it) startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)) } to 1f,
            cap("Connect") { if (!it) connect() } to 1f,
            cap("Keyboard") { if (!it) show(false) } to 1f,
            cap("Trackpad") { if (!it) show(true) } to 1f
        ))
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            fitsSystemWindows = true
            addView(top, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(board, LinearLayout.LayoutParams(-1, 0, 7f))
            addView(pad, LinearLayout.LayoutParams(-1, 0, 7f))
        }
        setContentView(root)
    }
}
