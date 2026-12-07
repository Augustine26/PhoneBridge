package com.phonebridge

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : Activity() {
    private lateinit var info: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 32, 32, 32) }
        info = TextView(this).apply { textSize = 18f }
        col.addView(info)
        fun btn(label: String, action: () -> Unit) = col.addView(Button(this).apply {
            text = label; setOnClickListener { action() } })

        btn("1. Grant permissions (SMS, calls, notifications)") { askPermissions() }
        btn("2. Start PhoneBridge") { startForegroundService(Intent(this, BridgeService::class.java)); refresh() }
        btn("3. Notification access (for notifications on PC)") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        btn("4. Accessibility (for controlling phone from PC)") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        btn("5. Allow screen sharing") {
            val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            startActivityForResult(mpm.createScreenCaptureIntent(), 100) }
        btn("6. Turn off battery optimisation (keeps it alive)") {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:$packageName"))) }
        btn("Stop PhoneBridge") {
            startService(Intent(this, BridgeService::class.java).setAction(BridgeService.ACTION_STOP)); refresh() }
        setContentView(ScrollView(this).apply { addView(col) })
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        val ips = NetworkInterface.getNetworkInterfaces().toList().flatMap { ni ->
            ni.inetAddresses.toList().filter { it is Inet4Address && !it.isLoopbackAddress }
                .map { "${ni.name}: ${it.hostAddress}" }
        }
        info.text = "Pairing code: ${BridgeService.pairCode(this)}\nPort: ${BridgeService.PORT}\n\n" +
            "Phone IP address(es):\n" + ips.joinToString("\n") +
            "\n\nEnter the IP and code in the PC app.\nOn a phone hotspot, use the hotspot IP (often 192.168.43.1)."
    }

    private fun askPermissions() {
        val p = mutableListOf(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS,
            Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE)
        if (Build.VERSION.SDK_INT >= 26) p += Manifest.permission.ANSWER_PHONE_CALLS
        if (Build.VERSION.SDK_INT >= 33) p += Manifest.permission.POST_NOTIFICATIONS
        requestPermissions(p.toTypedArray(), 1)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 100 && resultCode == RESULT_OK && data != null) {
            startForegroundService(Intent(this, BridgeService::class.java)
                .setAction(BridgeService.ACTION_SCREEN).putExtra("code", resultCode).putExtra("data", data))
        }
    }
}
