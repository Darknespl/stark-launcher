package pl.darknespl.starkhud

import android.content.Context
import android.graphics.Typeface

object Fonts {
    var display: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    var label: Typeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
    var mono: Typeface = Typeface.MONOSPACE
    private var done = false

    fun init(ctx: Context) {
        if (done) return
        done = true
        load(ctx, "fonts/Orbitron.ttf", "'wght' 600")?.let { display = it }
        load(ctx, "fonts/Rajdhani-SemiBold.ttf", null)?.let { label = it }
        load(ctx, "fonts/JetBrainsMono.ttf", "'wght' 400")?.let { mono = it }
    }

    private fun load(ctx: Context, path: String, variation: String?): Typeface? {
        return try {
            ctx.assets.open(path).close()
            val b = Typeface.Builder(ctx.assets, path)
            if (variation != null) b.setFontVariationSettings(variation)
            b.build()
        } catch (_: Exception) {
            null
        }
    }
}
