package com.example.chesshint

import android.content.Context
import android.graphics.*
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams as LP
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class ArrowView(c: Context) : View(c) {
    private var arrow: FloatArray? = null
    private var frame: RectF? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    fun set(a: FloatArray?, f: RectF?) { arrow = a; frame = f; invalidate() }

    override fun onDraw(cv: Canvas) {
        frame?.let { p.style = Paint.Style.STROKE; p.strokeWidth = 6f; p.color = Color.YELLOW; cv.drawRect(it, p) }
        arrow?.let { a ->
            val ang = atan2((a[3] - a[1]).toDouble(), (a[2] - a[0]).toDouble())
            val head = 55f
            val ex = a[2] - (cos(ang) * head * 0.6).toFloat()
            val ey = a[3] - (sin(ang) * head * 0.6).toFloat()
            p.style = Paint.Style.STROKE; p.strokeWidth = 22f; p.strokeCap = Paint.Cap.ROUND
            p.color = Color.argb(210, 0, 200, 0)
            cv.drawLine(a[0], a[1], ex, ey, p)
            val path = Path()
            path.moveTo(a[2], a[3])
            path.lineTo(a[2] - (cos(ang - 0.45) * head).toFloat(), a[3] - (sin(ang - 0.45) * head).toFloat())
            path.lineTo(a[2] - (cos(ang + 0.45) * head).toFloat(), a[3] - (sin(ang + 0.45) * head).toFloat())
            path.close()
            p.style = Paint.Style.FILL
            cv.drawPath(path, p)
        }
    }

    companion object {
        fun params(): LP {
            val lp = LP(
                LP.MATCH_PARENT, LP.MATCH_PARENT, LP.TYPE_APPLICATION_OVERLAY,
                LP.FLAG_NOT_FOCUSABLE or LP.FLAG_NOT_TOUCHABLE or LP.FLAG_LAYOUT_IN_SCREEN or LP.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= 28) lp.layoutInDisplayCutoutMode = LP.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            return lp
        }
    }
}
