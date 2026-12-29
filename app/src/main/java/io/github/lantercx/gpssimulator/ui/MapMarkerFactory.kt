package io.github.lantercx.gpssimulator.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable

/**
 * Custom crisp vector-drawn map markers matching the restrained blue/white Material 3 palette,
 * replacing osmdroid's dated default green hand pin.
 */
object MapMarkerFactory {

    /**
     * Refined teardrop location pin (Google Maps / Organic Maps style) for a selected point.
     */
    fun createSelectedPin(context: Context): Drawable {
        val d = context.resources.displayMetrics.density
        val w = (36 * d).toInt()
        val h = (44 * d).toInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)

        val cx = w / 2f
        val r = 13f * d
        val cy = r + 3f * d
        val tipY = h - 3f * d

        // Soft ground shadow
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(45, 0, 0, 0)
        }
        c.drawOval(cx - 7f * d, tipY - 2.5f * d, cx + 7f * d, tipY + 1.5f * d, shadowPaint)

        // Pin silhouette
        val path = Path().apply {
            moveTo(cx, tipY)
            cubicTo(cx - r * 0.45f, tipY - r * 0.65f, cx - r, cy + r * 0.55f, cx - r, cy)
            arcTo(cx - r, cy - r, cx + r, cy + r, 180f, 180f, false)
            cubicTo(cx + r, cy + r * 0.55f, cx + r * 0.45f, tipY - r * 0.65f, cx, tipY)
            close()
        }

        // Crisp white outer stroke
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL_AND_STROKE
            strokeWidth = 2.5f * d
        }
        c.drawPath(path, borderPaint)

        // Primary blue fill
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1A73E8")
            style = Paint.Style.FILL
        }
        c.drawPath(path, fillPaint)

        // Clean inner white dot
        val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        c.drawCircle(cx, cy, 4.5f * d, innerPaint)

        return BitmapDrawable(context.resources, bmp)
    }

    /**
     * Iconic blue dot with subtle translucent accuracy halo for active simulated position.
     */
    fun createActiveBlueDot(context: Context): Drawable {
        val d = context.resources.displayMetrics.density
        val size = (44 * d).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = size / 2f
        val cy = size / 2f

        // Translucent accuracy halo
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(46, 26, 115, 232)
        }
        c.drawCircle(cx, cy, 19f * d, haloPaint)

        // Soft drop shadow behind white ring
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(40, 0, 0, 0)
        }
        c.drawCircle(cx, cy + 1f * d, 10.5f * d, shadowPaint)

        // White border ring
        val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
        }
        c.drawCircle(cx, cy, 10f * d, whitePaint)

        // Core blue dot
        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1A73E8")
        }
        c.drawCircle(cx, cy, 7.2f * d, corePaint)

        return BitmapDrawable(context.resources, bmp)
    }

    /**
     * Compact circular badge for track Start ("起") or End ("终") points.
     */
    fun createEndpointBadge(context: Context, label: String, colorHex: String): Drawable {
        val d = context.resources.displayMetrics.density
        val size = (32 * d).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = size / 2f
        val cy = size / 2f

        val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(48, 0, 0, 0) }
        c.drawCircle(cx, cy + 1.2f * d, 13f * d, shadow)

        val whiteRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        c.drawCircle(cx, cy, 13f * d, whiteRing)

        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor(colorHex) }
        c.drawCircle(cx, cy, 10.8f * d, fill)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 10.5f * d
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        val baseline = cy - (textPaint.descent() + textPaint.ascent()) / 2f
        c.drawText(label, cx, baseline, textPaint)

        return BitmapDrawable(context.resources, bmp)
    }

    /**
     * Compact numbered waypoint marker for the route editor.
     * Selected waypoints get a clear translucent outer halo without obscuring the route line.
     */
    fun createWaypointBadge(context: Context, number: Int, isSelected: Boolean, isStart: Boolean, isEnd: Boolean): Drawable {
        val d = context.resources.displayMetrics.density
        val size = ((if (isSelected) 38 else 28) * d).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = size / 2f
        val cy = size / 2f

        val primaryColor = when {
            isStart -> Color.parseColor("#1E8E3E")
            isEnd -> Color.parseColor("#D93025")
            else -> Color.parseColor("#1A73E8")
        }

        if (isSelected) {
            val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(64, Color.red(primaryColor), Color.green(primaryColor), Color.blue(primaryColor))
            }
            c.drawCircle(cx, cy, 18f * d, halo)
        }

        val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(45, 0, 0, 0) }
        val r = (if (isSelected) 12.5f else 10.5f) * d
        c.drawCircle(cx, cy + 1f * d, r, shadow)

        val whiteRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        c.drawCircle(cx, cy, r, whiteRing)

        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = primaryColor }
        c.drawCircle(cx, cy, r - 2.2f * d, fill)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = (if (isSelected) 11f else 9.5f) * d
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        val baseline = cy - (textPaint.descent() + textPaint.ascent()) / 2f
        c.drawText(number.toString(), cx, baseline, textPaint)

        return BitmapDrawable(context.resources, bmp)
    }
}
