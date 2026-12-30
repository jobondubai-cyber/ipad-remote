@file:SuppressLint("MissingPermission")

package com.example.ipadremote

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.*
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.*
import java.util.concurrent.Executors
import kotlin.math.abs

class MainActivity : Activity() {
    private var hid: BluetoothHidDevice? = null
    private var host: BluetoothDevice? = null
    private var buttons = 0
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var status: TextView
    private val adapter get() = getSystemService(BluetoothManager::class.java).adapter

    private val descriptor = ("05010906A1018501050719E029E7150025017501950881029501750881019506750815002565050719002965" +
        "8100C005010902A10185020901A10005091901290315002501950375018102950175058101" +
        "05010930093109381581257F750895038106C0C0")
        .chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        buildScreen()
        if (Build.VERSION.SDK_INT >= 31) requestPermissions(
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE), 1
        ) else start()
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, results: IntArray) {
        if (results.isNotEmpty() && results.all { it == 0 }) start()
        else status.text = "Bluetooth permission din"
    }

    private fun start() {
        if (adapter?.isEnabled != true) {
            status.text = "Bluetooth on kore app abar khulun"
            return
        }
        adapter.getProfileProxy(this, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                val device = proxy as BluetoothHidDevice
                hid = device
                val sdp = BluetoothHidDeviceAppSdpSettings(
                    "iPad Remote", "Keyboard and mouse", "Me",
                    BluetoothHidDevice.SUBCLASS1_COMBO, descriptor
                )
                device.registerApp(sdp, null, null, mainExecutor, callback)
            }

            override fun onServiceDisconnected(profile: Int) {
                hid = null
            }
        }, BluetoothProfile.HID_DEVICE)
    }

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(device: BluetoothDevice?, registered: Boolean) {
            status.text = if (registered) "Ready. Connect chapun" else "Register hoyni"
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            if (state == BluetoothProfile.STATE_CONNECTED) {
                host = device
                status.text = "Connected: ${device.name}"
            } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                host = null
                status.text = "Disconnected"
            }
        }
    }

    private fun chooseDevice() {
        val list = adapter?.bondedDevices?.toList() ?: return
        AlertDialog.Builder(this).setTitle("iPad select korun")
            .setItems(list.map { it.name }.toTypedArray()) { _, i -> hid?.connect(list[i]) }
            .show()
    }

    private fun mouse(dx: Int, dy: Int, wheel: Int = 0) {
        val h = host ?: return
        hid?.sendReport(h, 2, byteArrayOf(
            buttons.toByte(), dx.coerceIn(-127, 127).toByte(),
            dy.coerceIn(-127, 127).toByte(), wheel.coerceIn(-127, 127).toByte()
        ))
    }

    private fun click(button: Int) {
        buttons = button
        mouse(0, 0)
        buttons = 0
        mouse(0, 0)
    }

    private fun key(code: Int, shift: Boolean = false) {
        worker.execute {
            val h = host ?: return@execute
            val report = ByteArray(8)
            if (shift) report[0] = 2
            report[2] = code.toByte()
            hid?.sendReport(h, 1, report)
            Thread.sleep(10)
            hid?.sendReport(h, 1, ByteArray(8))
            Thread.sleep(10)
        }
    }

    private fun type(c: Char) {
        val plain = "abcdefghijklmnopqrstuvwxyz1234567890\n\u001b\b\t -=[]\\#;'`,./"
        val shifted = "ABCDEFGHIJKLMNOPQRSTUVWXYZ!@#\$%^&*()\u0000\u0000\u0000\u0000\u0000_+{}|\u0000:\"~<>?"
        val p = plain.indexOf(c)
        val s = shifted.indexOf(c)
        if (p >= 0) key(p + 4) else if (s >= 0) key(s + 4, true)
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { action() }
    }

    private fun row(vararg views: View) = LinearLayout(this).apply {
        views.forEach { addView(it, LinearLayout.LayoutParams(0, -2, 1f)) }
    }

    private fun holdButton(label: String, bit: Int) = Button(this).apply {
        text = label
        setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                buttons = bit
                mouse(0, 0)
            } else if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                buttons = 0
                mouse(0, 0)
            }
            true
        }
    }

    private fun trackpad() = View(this).apply {
        setBackgroundColor(0xFF333333.toInt())
        var x = 0f
        var y = 0f
        var restX = 0f
        var restY = 0f
        var scroll = 0f
        var travel = 0f
        var fingers = 1
        setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x = e.x
                    y = e.y
                    travel = 0f
                    fingers = 1
                }
                MotionEvent.ACTION_POINTER_DOWN -> fingers = maxOf(fingers, e.pointerCount)
                MotionEvent.ACTION_POINTER_UP -> {
                    val keep = if (e.actionIndex == 0) 1 else 0
                    x = e.getX(keep)
                    y = e.getY(keep)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.x - x
                    val dy = e.y - y
                    x = e.x
                    y = e.y
                    travel += abs(dx) + abs(dy)
                    if (e.pointerCount > 1) {
                        scroll += dy / 30
                        val step = scroll.toInt()
                        scroll -= step
                        if (step != 0) mouse(0, 0, step)
                    } else {
                        restX += dx * 1.3f
                        restY += dy * 1.3f
                        val mx = restX.toInt()
                        val my = restY.toInt()
                        restX -= mx
                        restY -= my
                        if (mx != 0 || my != 0) mouse(mx, my)
                    }
                }
                MotionEvent.ACTION_UP ->
                    if (travel < 20 && e.eventTime - e.downTime < 250) click(if (fingers > 1) 2 else 1)
            }
            true
        }
    }

    private fun buildScreen() {
        status = TextView(this).apply {
            text = "Starting..."
            textSize = 18f
        }
        val input = EditText(this).apply {
            hint = "Ekhane type korun (English)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        input.addTextChangedListener(object : TextWatcher {
            var old = ""
            override fun beforeTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {
                old = s.toString()
            }
            override fun onTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {
                val now = s.toString()
                val same = old.commonPrefixWith(now).length
                repeat(old.length - same) { key(42) }
                now.substring(same).forEach { type(it) }
            }
            override fun afterTextChanged(s: Editable) {}
        })

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(status)
            addView(row(
                button("Visible") { startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)) },
                button("Connect") { chooseDevice() }
            ))
            addView(input)
            addView(row(button("⌫") { key(42) }, button("Enter") { key(40) },
                button("Esc") { key(41) }, button("Tab") { key(43) }))
            addView(row(button("←") { key(80) }, button("↑") { key(82) },
                button("↓") { key(81) }, button("→") { key(79) }))
            addView(trackpad(), LinearLayout.LayoutParams(-1, 0, 1f))
            addView(row(holdButton("Left", 1), holdButton("Right", 2)))
        }
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener { v, insets ->
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(i.left, i.top, i.right, i.bottom)
                insets
            }
        } else root.fitsSystemWindows = true
        setContentView(root)
    }

    override fun onDestroy() {
        hid?.unregisterApp()
        worker.shutdown()
        super.onDestroy()
    }
}
