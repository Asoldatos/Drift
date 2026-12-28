package app.drift.wallpaper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.format.DateFormat
import androidx.core.content.res.ResourcesCompat
import app.drift.R
import java.util.Date
import java.util.Locale

/** The time as a picture, to stand between the background and the subject. */
object ClockFace {
    fun draw(c: Context): Bitmap {
        val now = Date(); val w = 960; val h = 420; val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val g = Canvas(b); val loc = Locale.getDefault()
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF2FFFFFF.toInt(); textAlign = Paint.Align.CENTER; typeface = ResourcesCompat.getFont(c, R.font.commissioner) ?: Typeface.DEFAULT; setShadowLayer(26f, 0f, 4f, 0x50000000) }
        p.fontVariationSettings = "'wght' 560"; p.textSize = 300f
        val t = java.text.SimpleDateFormat(if (DateFormat.is24HourFormat(c)) "HH:mm" else "h:mm", loc).format(now)
        while (p.measureText(t) > w - 60) p.textSize -= 8
        g.drawText(t, w / 2f, 375f, p)
        p.fontVariationSettings = "'wght' 500"; p.textSize = 54f; g.drawText(java.text.SimpleDateFormat(DateFormat.getBestDateTimePattern(loc, "EEEEdMMMM"), loc).format(now), w / 2f, 84f, p); return b
    }
}
