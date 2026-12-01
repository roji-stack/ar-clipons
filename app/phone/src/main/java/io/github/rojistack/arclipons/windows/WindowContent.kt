package io.github.rojistack.arclipons.windows

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What a virtual window shows. Content is drawn with Android Canvas into a bitmap, which is
 * uploaded as a GL texture whenever [needsRedraw] says so. Real apps use [AppWindow] instead.
 */
abstract class WindowContent(val title: String) {
    abstract fun needsRedraw(nowMs: Long): Boolean
    abstract fun drawBody(c: Canvas, area: RectF, p: Paint)

    fun render(c: Canvas, p: Paint) {
        val w = c.width.toFloat(); val h = c.height.toFloat()
        c.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
        p.reset(); p.isAntiAlias = true
        p.color = Color.argb(235, 22, 26, 36)
        c.drawRoundRect(0f, 0f, w, h, 28f, 28f, p)
        p.color = Color.argb(255, 40, 48, 66)
        c.drawRect(0f, 0f, w, 84f, p)
        p.color = Color.WHITE; p.textSize = 46f; p.typeface = Typeface.DEFAULT_BOLD
        c.drawText(title, 32f, 60f, p)
        p.typeface = Typeface.DEFAULT
        drawBody(c, RectF(32f, 110f, w - 32f, h - 24f), p)
    }
}

class ClockContent : WindowContent("Clock") {
    private val fmtTime = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val fmtDate = SimpleDateFormat("EEEE, d MMMM yyyy", Locale.getDefault())
    private var lastSecond = -1L

    override fun needsRedraw(nowMs: Long): Boolean {
        val s = nowMs / 1000
        return (s != lastSecond).also { lastSecond = s }
    }

    override fun drawBody(c: Canvas, area: RectF, p: Paint) {
        val now = Date()
        p.color = Color.WHITE; p.textSize = 190f; p.typeface = Typeface.MONOSPACE
        c.drawText(fmtTime.format(now), area.left, area.top + 230f, p)
        p.textSize = 52f; p.typeface = Typeface.DEFAULT; p.color = Color.rgb(170, 190, 220)
        c.drawText(fmtDate.format(now), area.left, area.top + 340f, p)
    }
}

class StatusContent(private val stats: FrameStats) : WindowContent("Status") {
    private var last = 0L
    override fun needsRedraw(nowMs: Long) = (nowMs - last >= 250).also { if (it) last = nowMs }

    override fun drawBody(c: Canvas, area: RectF, p: Paint) {
        p.color = Color.WHITE; p.textSize = 50f; p.typeface = Typeface.MONOSPACE
        var y = area.top + 50f
        for (line in stats.lines()) { c.drawText(line, area.left, y, p); y += 70f }
    }
}

class NoteContent(title: String, private val text: String) : WindowContent(title) {
    private var drawn = false
    override fun needsRedraw(nowMs: Long) = (!drawn).also { drawn = true }

    override fun drawBody(c: Canvas, area: RectF, p: Paint) {
        p.color = Color.rgb(220, 228, 240); p.textSize = 44f
        var y = area.top + 40f
        for (line in text.lines()) { c.drawText(line, area.left, y, p); y += 58f }
    }
}

/** Per-frame numbers shown on the Status window and the phone overlay. GL thread writes, UI reads. */
class FrameStats {
    @Volatile var fps = 0f
    @Volatile var poseStatus = ""
    @Volatile var mode = ""
    @Volatile var windowCount = 0
    @Volatile var appsLive = 0
    @Volatile var appsPaused = 0
    @Volatile var x = 0f
    @Volatile var y = 0f
    @Volatile var z = 0f

    private var frames = 0
    private var windowStartNs = 0L

    fun tick(nowNs: Long) {
        if (windowStartNs == 0L) windowStartNs = nowNs
        frames++
        val dt = nowNs - windowStartNs
        if (dt >= 500_000_000L) {
            fps = frames * 1e9f / dt
            frames = 0; windowStartNs = nowNs
        }
    }

    fun lines() = listOf(
        "fps     %5.1f".format(fps),
        "pose    $poseStatus",
        "mode    $mode",
        "head    %+.2f %+.2f %+.2f m".format(x, y, z),
        "windows $windowCount",
        "apps    $appsLive live, $appsPaused paused",
    )
}
