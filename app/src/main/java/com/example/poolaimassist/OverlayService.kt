package com.example.poolaimassist

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.IBinder
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import androidx.core.app.NotificationCompat
import kotlin.math.*

class OverlayService : Service() {
    companion object {
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        private const val CHANNEL_ID = "pool_aim_assist_channel"
        private const val NOTIFICATION_ID = 1
    }
    private var projection: MediaProjection? = null
    private var capture: CaptureEngine? = null
    private var windowManager: WindowManager? = null
    private var guide: ExtensionView? = null
    private var stopButton: Button? = null
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildNotification())
        if (projection != null) return START_NOT_STICKY
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val resultData: Intent? = intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        if (resultCode != Activity.RESULT_OK || resultData == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val p = manager.getMediaProjection(resultCode, resultData)
            projection = p
            p.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopSelf() }
            }, Handler(Looper.getMainLooper()))
            addWindows()
            capture = CaptureEngine(this, p) { bitmap -> processFrame(bitmap) }
            capture?.start()
        } catch (e: Exception) {
            android.util.Log.e("LineExtender", "Could not start screen capture", e)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun processFrame(bitmap: Bitmap) {
        var sampled = bitmap
        try {
            if (bitmap.width <= bitmap.height) {
                guide?.update(null, 0, 0)
                return
            }
            if (bitmap.width > 1536) {
                val h = (bitmap.height * 1536.0 / bitmap.width).roundToInt().coerceAtLeast(1)
                sampled = Bitmap.createScaledBitmap(bitmap, 1536, h, true)
            }
            val w = sampled.width
            val h = sampled.height
            val pixels = IntArray(w * h)
            sampled.getPixels(pixels, 0, w, 0, 0, w, h)
            val paths = LineDetector.find(pixels, w, h)
            val sx = bitmap.width.toFloat() / w
            val sy = bitmap.height.toFloat() / h
            fun scaled(line: AimLine) = AimLine(line.x*sx, line.y*sy, line.dx*sx, line.dy*sy)
            guide?.update(paths?.let { AimPaths(it.target?.let { t -> scaled(t) }, it.cue?.let { c -> scaled(c) }) }, bitmap.width, bitmap.height)
        } catch (e: Exception) {
            guide?.update(null, 0, 0)
            android.util.Log.e("LineExtender", "Frame processing failed", e)
        } finally {
            if (sampled !== bitmap && !sampled.isRecycled) sampled.recycle()
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun addWindows() {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val v = ExtensionView(this)
        guide = v
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.alpha = 0.75f
        if (Build.VERSION.SDK_INT >= 28) params.layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        wm.addView(v, params)
        val button = Button(this).apply {
            text = "Stop"
            setOnClickListener { stopSelf() }
        }
        stopButton = button
        val controls = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        )
        controls.gravity = Gravity.TOP or Gravity.START
        controls.x = 24
        controls.y = 120
        wm.addView(button, controls)
    }

    private fun buildNotification(): Notification {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Line Extender", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Line Extender")
            .setContentText("Extending the visible short guideline")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        capture?.stop()
        capture = null
        guide?.let { runCatching { windowManager?.removeView(it) } }
        stopButton?.let { runCatching { windowManager?.removeView(it) } }
        projection?.stop()
        projection = null
        super.onDestroy()
    }
}

private class ExtensionView(context: Context) : View(context) {
    private data class Frame(val paths: AimPaths?, val w: Int, val h: Int)
    @Volatile private var frame = Frame(null, 0, 0)
    private val origin = IntArray(2)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(255, 230, 30)
        style = Paint.Style.STROKE
    }

    fun update(paths: AimPaths?, w: Int, h: Int) {
        frame = Frame(paths, w, h)
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val f = frame
        val paths = f.paths ?: return
        if (f.w == 0 || f.h == 0) return
        getLocationOnScreen(origin)
        val s = f.w / 1536f
        paint.strokeWidth = max(2.0f, 2.6f * s)
        val target = paths.target?.let { BankGeometry.trace(it, f.w, f.h) }
        canvas.save()
        canvas.clipRect(f.w*.17f-origin[0], f.h*.17f-origin[1],
            f.w*.83f-origin[0], f.h*.98f-origin[1])
        paint.color = Color.rgb(255, 230, 30)
        paint.pathEffect = null
        for (segment in target?.segments.orEmpty()) {
            canvas.drawLine(segment.x1-origin[0], segment.y1-origin[1],
                segment.x2-origin[0], segment.y2-origin[1], paint)
        }
        paths.cue?.let { cue ->
            val route = BankGeometry.trace(cue, f.w, f.h)
            paint.color = if (route.pocket) Color.rgb(255, 65, 65) else Color.WHITE
            paint.strokeWidth = max(1.8f, 2.2f*s)
            paint.pathEffect = DashPathEffect(floatArrayOf(10f*s, 7f*s), 0f)
            for (segment in route.segments) {
                canvas.drawLine(segment.x1-origin[0], segment.y1-origin[1],
                    segment.x2-origin[0], segment.y2-origin[1], paint)
            }
            paint.pathEffect = null
        }
        canvas.restore()
    }
}
