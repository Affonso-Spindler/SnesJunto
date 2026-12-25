package com.affonso.snesjunto.input

import kotlin.math.abs
import kotlin.math.hypot

/** Posição dos controles na tela, em pixels, para uma área deitada de [width] x [height]. */
class TouchLayout(width: Float, height: Float) {
    data class Circle(val x: Float, val y: Float, val r: Float)
    data class Button(val button: Int, val label: String, val x: Float, val y: Float, val r: Float)

    val dpad = Circle(height * .38f, height * .60f, height * .30f)

    val buttons: List<Button> = run {
        val cx = width - height * .38f
        val cy = height * .60f
        val d = height * .18f
        val r = height * .115f
        listOf(
            Button(Buttons.X, "X", cx, cy - d, r), Button(Buttons.B, "B", cx, cy + d, r),
            Button(Buttons.Y, "Y", cx - d, cy, r), Button(Buttons.A, "A", cx + d, cy, r),
            Button(Buttons.L, "L", height * .20f, height * .13f, r), Button(Buttons.R, "R", width - height * .20f, height * .13f, r),
            Button(Buttons.SELECT, "Select", width / 2 - height * .16f, height * .92f, height * .07f),
            Button(Buttons.START, "Start", width / 2 + height * .16f, height * .92f, height * .07f),
        )
    }

    fun maskFor(points: List<Pair<Float, Float>>): Int {
        var mask = 0
        for ((x, y) in points) {
            mask = mask or direction(x - dpad.x, y - dpad.y)
            buttons.filter { hypot(x - it.x, y - it.y) <= it.r }.minByOrNull { hypot(x - it.x, y - it.y) }?.let { mask = mask or it.button }
        }
        return GamepadMapper.cancelOpposites(mask)
    }

    private fun direction(dx: Float, dy: Float): Int {
        val dist = hypot(dx, dy)
        if (dist > dpad.r || dist < dpad.r * .2f) return 0
        var m = 0
        // tan(22,5°): cada uma das oito direções ocupa a mesma fatia.
        if (abs(dx) > abs(dy) * .414f) m = m or if (dx < 0) Buttons.LEFT else Buttons.RIGHT
        if (abs(dy) > abs(dx) * .414f) m = m or if (dy < 0) Buttons.UP else Buttons.DOWN
        return m
    }
}
