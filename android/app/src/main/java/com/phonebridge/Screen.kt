package com.phonebridge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import android.util.DisplayMetrics
import android.view.WindowManager
import java.io.ByteArrayOutputStream

/** Screen capture. Frames are JPEGs sent as binary WebSocket messages while [active] is true. */
object Screen {
    @Volatile var active = false
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var last = 0L

    val available get() = projection != null

    @Suppress("DEPRECATION")
    fun realMetrics(ctx: Context): DisplayMetrics {
        val dm = DisplayMetrics()
        (ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(dm)
        return dm
    }

    fun attach(ctx: Context, mp: MediaProjection) {
        release()
        projection = mp
        val dm = realMetrics(ctx)
        val w = (dm.widthPixels / 2) and 1.inv()
        val h = (dm.heightPixels / 2) and 1.inv()
        thread = HandlerThread("screen").also { it.start() }
        val handler = Handler(thread!!.looper)
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { release() }
        }, handler)
        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        reader = r
        display = mp.createVirtualDisplay("phonebridge", w, h, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, handler)
        r.setOnImageAvailableListener({ rd ->
            val img = rd.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val now = System.currentTimeMillis()
                if (!active || now - last < 110) return@setOnImageAvailableListener
                last = now
                val plane = img.planes[0]
                val pw = plane.rowStride / plane.pixelStride
                val bmp = Bitmap.createBitmap(pw, h, Bitmap.Config.ARGB_8888)
                bmp.copyPixelsFromBuffer(plane.buffer)
                val crop = if (pw != w) Bitmap.createBitmap(bmp, 0, 0, w, h) else bmp
                val out = ByteArrayOutputStream()
                crop.compress(Bitmap.CompressFormat.JPEG, 55, out)
                Bridge.server?.sendAllBytes(out.toByteArray())
            } finally { img.close() }
        }, handler)
    }

    fun release() {
        active = false
        try { display?.release() } catch (_: Exception) {}
        try { reader?.close() } catch (_: Exception) {}
        try { projection?.stop() } catch (_: Exception) {}
        thread?.quitSafely()
        display = null; reader = null; projection = null; thread = null
    }
}
