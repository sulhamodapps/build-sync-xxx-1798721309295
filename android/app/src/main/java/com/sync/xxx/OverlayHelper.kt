package com.sync.xxx

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Html
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.webkit.WebView
import android.widget.TextView

/**
 * Pop-up pesan admin di atas aplikasi lain (SYSTEM_ALERT_WINDOW).
 * - Hanya tampil kalau user sudah memberi izin "Tampil di atas aplikasi lain".
 * - Tanpa izin: jadi notifikasi biasa. Pesan tetap ada di users/{uid}/overlays,
 *   jadi muncul di dalam app saat dibuka.
 * - Pesan ditutup dengan tombol Oke, lalu dihapus dari database.
 */
object OverlayHelper {
    private const val TAG = "OverlayHelper"
    private val main = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<Item>()
    private var shownView: View? = null
    private var shownWeb: WebView? = null
    private var wm: WindowManager? = null

    class Item(val uid: String, val key: String, val text: String)

    fun canDraw(ctx: Context): Boolean = Settings.canDrawOverlays(ctx)

    // Dipanggil dari ChatPoller (thread background)
    fun enqueue(ctx: Context, uid: String, key: String, text: String) {
        val app = ctx.applicationContext
        main.post {
            if (!canDraw(app)) {
                NotifHelper.showChat(app, "Pesan dari Admin", toPlain(text), "admin_msg")
                return@post
            }
            queue.addLast(Item(uid, key, text))
            if (shownView == null) showNext(app)
        }
    }

    @SuppressLint("NewApi")
    private fun showNext(app: Context) {
        val item = queue.removeFirstOrNull() ?: return
        val w = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val type = if (Build.VERSION.SDK_INT >= 26) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        try {
            val root = buildView(app, item)
            w.addView(root, lp)
            shownView = root
            wm = w
        } catch (e: Exception) {
            Log.w(TAG, "gagal menampilkan overlay: ${e.message}")
            NotifHelper.showChat(app, "Pesan dari Admin", toPlain(item.text), "admin_msg")
            showNext(app)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildView(app: Context, item: Item): View {
        val root = FrameLayout(app).apply {
            setBackgroundColor(0xFFFFFFFF.toInt())
            isClickable = true
        }
        // HTML ditampilkan persis seperti yang dikirim admin, full layar.
        val web = WebView(app).apply {
            setBackgroundColor(0xFFFFFFFF.toInt())
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            loadDataWithBaseURL(null, item.text, "text/html", "UTF-8", null)
        }
        shownWeb = web
        val ok = TextView(app).apply {
            text = "Oke"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(0xFF0A84FF.toInt())
                cornerRadius = dp(app, 14).toFloat()
            }
            setPadding(dp(app, 36), dp(app, 12), dp(app, 36), dp(app, 12))
            isClickable = true
            setOnClickListener { dismiss(app, item) }
        }
        root.addView(web, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(ok, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(app, 28) })
        return root
    }

    private fun dismiss(app: Context, item: Item) {
        removeView()
        ChatPoller.ackOverlay(app, item.uid, item.key)
        showNext(app)
    }

    private fun removeView() {
        val v = shownView ?: return
        try { wm?.removeView(v) } catch (_: Exception) {}
        shownView = null
        shownWeb?.let { try { it.stopLoading(); it.destroy() } catch (_: Exception) {} }
        shownWeb = null
    }

    // HTML dasar (b, i, br, a, font, dll) jadi teks berformat. Script dan CSS tidak dijalankan.
    @Suppress("DEPRECATION")
    private fun toSpanned(s: String): CharSequence =
        if (Build.VERSION.SDK_INT >= 24) Html.fromHtml(s, Html.FROM_HTML_MODE_COMPACT) else Html.fromHtml(s)

    fun toPlain(s: String): String = toSpanned(s).toString().trim()

    private fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()
}
