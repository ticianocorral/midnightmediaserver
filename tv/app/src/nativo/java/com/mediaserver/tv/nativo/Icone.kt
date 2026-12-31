package com.mediaserver.tv.nativo

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import androidx.core.graphics.PathParser

/** Icone de traco, do mesmo conjunto do prototipo (caminhos SVG em 24 x 24). */
@SuppressLint("ViewConstructor")
class Icone(ui: Ui, caminho: String, private val tam: Number, cor: Int, espessura: Float = 2f) : View(ui.ctx) {
    private val path: Path = PathParser.createPathFromPathData(caminho)
    private val lado = ui.px(tam)
    private val tinta = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = espessura
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = cor
    }
    var cor: Int
        get() = tinta.color
        set(v) { tinta.color = v; invalidate() }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(lado, lado)

    override fun onDraw(c: Canvas) {
        val k = width / 24f
        c.save()
        c.scale(k, k)
        c.drawPath(path, tinta)
        c.restore()
    }

    companion object {
        const val PLAY = "M7 4l13 8-13 8z"
        const val OK = "M4 12l6 6L20 6"
    }
}
