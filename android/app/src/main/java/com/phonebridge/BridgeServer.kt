package com.phonebridge

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Telephony
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.util.Base64
import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.InetSocketAddress
import java.util.Collections

/**
 * WebSocket server running on the phone. The PC must send {"type":"hello","code":"<pairing code>"}
 * first; everything else is ignored until that succeeds. See docs/PROTOCOL.md.
 */
class BridgeServer(private val ctx: Context, port: Int, private val pairCode: String) :
    WebSocketServer(InetSocketAddress(port)) {

    private val authed: MutableSet<WebSocket> = Collections.synchronizedSet(HashSet())
    private val uploads = HashMap<String, FileOutputStream>()

    init { isReuseAddr = true; connectionLostTimeout = 30 }

    val shareDir: File get() = File(ctx.getExternalFilesDir(null), "PhoneBridge").also { it.mkdirs() }

    override fun onOpen(conn: WebSocket, handshake: ClientHandshake) {}
    override fun onStart() {}
    override fun onError(conn: WebSocket?, ex: Exception) {}
    override fun onClose(conn: WebSocket, code: Int, reason: String?, remote: Boolean) {
        authed.remove(conn)
        if (authed.isEmpty()) Screen.active = false
    }

    fun sendAll(text: String) {
        synchronized(authed) { authed.forEach { if (it.isOpen) it.send(text) } }
    }
    fun sendAllBytes(b: ByteArray) {
        synchronized(authed) { authed.forEach { if (it.isOpen) it.send(b) } }
    }

    override fun onMessage(conn: WebSocket, message: String) {
        val j = try { JSONObject(message) } catch (e: Exception) { return }
        val type = j.optString("type")
        if (conn !in authed) {
            if (type == "hello" && j.optString("code") == pairCode) {
                authed.add(conn)
                conn.send(JSONObject().put("type", "hello_ok")
                    .put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
                    .put("android", Build.VERSION.SDK_INT)
                    .put("screenAvailable", Screen.available)
                    .put("controlEnabled", ControlService.inst != null).toString())
            } else conn.close()
            return
        }
        try { handle(conn, type, j) } catch (e: Exception) {
            conn.send(JSONObject().put("type", "error").put("for", type).put("message", e.message ?: "error").toString())
        }
    }

    private fun handle(conn: WebSocket, type: String, j: JSONObject) {
        when (type) {
            "ping" -> conn.send("""{"type":"pong"}""")
            "getSms" -> conn.send(readSms(j.optInt("limit", 100)).toString())
            "sendSms" -> {
                sendSms(j.getString("to"), j.getString("body"))
                conn.send("""{"type":"sendSms_result","ok":true}""")
            }
            "call" -> {
                val tm = ctx.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
                @Suppress("MissingPermission")
                tm.placeCall(Uri.fromParts("tel", j.getString("number"), null), null)
            }
            "endCall" -> {
                if (Build.VERSION.SDK_INT >= 28) {
                    val tm = ctx.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
                    @Suppress("MissingPermission")
                    tm.endCall()
                }
            }
            "wake" -> {
                val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
                @Suppress("DEPRECATION")
                val wl = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "phonebridge:wake")
                wl.acquire(5000)
            }
            "listFiles" -> {
                val arr = JSONArray()
                shareDir.listFiles()?.sortedBy { it.name }?.forEach {
                    if (it.isFile) arr.put(JSONObject().put("name", it.name).put("size", it.length()))
                }
                conn.send(JSONObject().put("type", "files").put("items", arr).toString())
            }
            "getFile" -> Thread { sendFile(conn, File(j.getString("name")).name) }.start()
            "putFile" -> receiveChunk(conn, j)
            "screenStart" -> {
                Screen.active = Screen.available
                conn.send(JSONObject().put("type", "screen_state")
                    .put("available", Screen.available).put("active", Screen.active).toString())
            }
            "screenStop" -> {
                Screen.active = false
                conn.send(JSONObject().put("type", "screen_state")
                    .put("available", Screen.available).put("active", false).toString())
            }
            "tap", "swipe", "key" -> remote(type, j)
        }
    }

    private fun remote(type: String, j: JSONObject) {
        val c = ControlService.inst ?: throw Exception("Accessibility service is not enabled on the phone")
        val dm = Screen.realMetrics(ctx)
        val w = dm.widthPixels.toFloat(); val h = dm.heightPixels.toFloat()
        when (type) {
            "tap" -> c.tap(j.getDouble("x").toFloat() * w, j.getDouble("y").toFloat() * h)
            "swipe" -> c.swipe(
                j.getDouble("x1").toFloat() * w, j.getDouble("y1").toFloat() * h,
                j.getDouble("x2").toFloat() * w, j.getDouble("y2").toFloat() * h,
                j.optLong("ms", 250))
            "key" -> c.key(j.getString("name"))
        }
    }

    private fun readSms(limit: Int): JSONObject {
        val items = JSONArray()
        ctx.contentResolver.query(
            Telephony.Sms.CONTENT_URI,
            arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE),
            null, null, "date DESC")?.use { c ->
            var n = 0
            while (c.moveToNext() && n < limit) {
                items.put(JSONObject().put("address", c.getString(0) ?: "").put("body", c.getString(1) ?: "")
                    .put("date", c.getLong(2)).put("box", c.getInt(3)))   // box: 1 inbox, 2 sent
                n++
            }
        }
        return JSONObject().put("type", "sms").put("items", items)
    }

    private fun sendSms(to: String, body: String) {
        val sm = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java)
        else @Suppress("DEPRECATION") SmsManager.getDefault()
        sm.sendMultipartTextMessage(to, null, sm.divideMessage(body), null, null)
    }

    private fun sendFile(conn: WebSocket, name: String) {
        val f = File(shareDir, name)
        if (!f.isFile) { conn.send(JSONObject().put("type", "error").put("for", "getFile").put("message", "not found").toString()); return }
        val buf = ByteArray(192 * 1024)
        f.inputStream().use { ins ->
            var seq = 0
            while (true) {
                val n = ins.read(buf)
                val last = n < buf.size
                val data = Base64.encodeToString(buf, 0, maxOf(n, 0), Base64.NO_WRAP)
                conn.send(JSONObject().put("type", "fileData").put("name", name)
                    .put("seq", seq++).put("last", last).put("data", data).toString())
                if (last) break
            }
        }
    }

    private fun receiveChunk(conn: WebSocket, j: JSONObject) {
        val name = File(j.getString("name")).name
        val seq = j.getInt("seq")
        val bytes = Base64.decode(j.getString("data"), Base64.DEFAULT)
        synchronized(uploads) {
            val out = if (seq == 0) FileOutputStream(File(shareDir, name)).also { uploads[name] = it } else uploads[name]
            out?.write(bytes)
            if (j.optBoolean("last")) {
                out?.close(); uploads.remove(name)
                conn.send(JSONObject().put("type", "putFile_done").put("name", name).toString())
            }
        }
    }
}
