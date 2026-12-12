/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.wallpaper

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RuntimeShader

/**
 * AGSL shader for snare strobe flashes.
 *
 * Renders a tight high-power core with a wider exponential bloom, premultiplied output
 * so the glow blends correctly over the black wallpaper background. Center is passed in
 * absolute surface coordinates; callers do NOT need to translate the canvas.
 *
 * API 33+ only — callers must guard on hardware canvas, exactly like [HomeRingShader].
 *
 * NOTE: SkSL has no `f` suffix on float literals. All literals below are plain decimals.
 */
object HomeStrobeShader {

    private val SHADER_SRC = """
        uniform float2 center;
        uniform float radius;
        uniform float alpha;
        uniform float intensity;
        uniform float cr, cg, cb;

        half4 main(float2 fragCoord) {
            float dist = length(fragCoord - center);

            // Tight, high-power core + wider exponential bloom.
            float coreFalloff = radius * 0.25;
            float bloomFalloff = radius * 1.8;

            float core = exp(-dist / coreFalloff) * 3.0;
            float bloom = exp(-dist / bloomFalloff) * 1.2;
            // Soft radial window: alpha is exactly 0 beyond radius*18, so the glow
            // can never be clipped by a geometry edge with a visible line. The window
            // starts at radius*12 where the bloom is already ~0.1% of its peak, so it
            // does not alter the visible glow at all.
            float window = 1.0 - smoothstep(radius * 12.0, radius * 18.0, dist);
            float glow = (core + bloom) * intensity * window;

            float a = clamp(glow * alpha, 0.0, 1.0);

            return half4(cr * a, cg * a, cb * a, a);
        }
    """.trimIndent()

    /**
     * Compiles the AGSL. Throws if SkSL fails to compile; callers wrap in try/catch.
     */
    fun compile(): RuntimeShader = RuntimeShader(SHADER_SRC)

    /**
     * Draws one strobe flash over [left,top,right,bottom]. The shader computes distance
     * from [centerX],[centerY] per-pixel and fades alpha to exactly 0 at
     * `radiusPx * 18`, so no geometry edge can ever clip the glow with a visible line
     * as long as the rect extends past that cutoff (callers pass the full canvas).
     *
     * [alpha] is the decaying envelope (1.0 on hit, eases toward 0); [intensity] is a
     * constant power boost.
     */
    fun draw(
        shader: RuntimeShader?,
        canvas: Canvas,
        paint: Paint,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        centerX: Float,
        centerY: Float,
        radiusPx: Float,
        alpha: Float,
        intensity: Float,
        color: Int,
    ) {
        val s = shader ?: return
        s.setFloatUniform("center", centerX, centerY)
        s.setFloatUniform("radius", radiusPx)
        s.setFloatUniform("alpha", alpha)
        s.setFloatUniform("intensity", intensity)
        s.setFloatUniform("cr", Color.red(color) / 255f)
        s.setFloatUniform("cg", Color.green(color) / 255f)
        s.setFloatUniform("cb", Color.blue(color) / 255f)

        paint.shader = s
        paint.style = Paint.Style.FILL
        canvas.drawRect(left, top, right, bottom, paint)
        paint.shader = null
    }
}
