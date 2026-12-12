package app.framed.camera.presets

import app.framed.camera.model.EffectsParams
import app.framed.camera.model.LightParams

/** Three print densities anchor the tone response. Chroma is restored independently. */
internal object StudioLooks {
    private fun print(
        name: String, description: String, black: Long, gray: Long, white: Long,
        saturation: Float, contrast: Float, grain: Float = 0f, bloom: Float = 0f,
        red: Float = 0.213f, blue: Float = 0.072f,
    ): FilmLookPreset {
        val inks = listOf(black, gray, white)
        fun ramp(shift: Int) = inks.map { ((it shr shift) and 255L) / 255f }
        val reds = ramp(16)
        val greens = ramp(8)
        val blues = ramp(0)
        return FilmLookPreset(
            id = name.lowercase(), code = name.uppercase(), name = name, tagline = description,
            isoBadge = if (grain > 0.12f) "400" else "100",
            swatchColors = inks.map { it or 0xff000000L }, isMonochrome = saturation == 0f,
            defaultLight = LightParams(highlights = -0.07f),
            defaultEffects = EffectsParams(grainAmount = grain, glow = bloom),
        ) { r, g, b ->
            val y = red * r + (1f - red - blue) * g + blue * b
            val tone = (y + contrast * y * (1f - y) * (2f * y - 1f)).coerceIn(0f, 1f)
            val t = tone * 2f
            // Quadratic through the measured black, middle gray and paper white.
            fun channel(v: Float, ink: List<Float>): Float {
                val neutral = ink[0] + (ink[1] - ink[0]) * t +
                    (ink[2] - 2f * ink[1] + ink[0]) * t * (t - 1f) * 0.5f
                return (neutral + (v - y) * saturation).coerceIn(0f, 1f)
            }
            Triple(channel(r, reds), channel(g, greens), channel(b, blues))
        }
    }

    val collection = listOf(
        print("Linen", "Soft warm portrait", 0x171415, 0x998c82, 0xfff8ec, .85f, -.10f, .05f),
        print("Petal", "Rosy skin and soft whites", 0x20161f, 0x9a8189, 0xfff8f6, .80f, .08f, .04f, .08f),
        print("Pearl", "Airy cool portrait", 0x181b23, 0x90939b, 0xfdffff, .72f, -.18f, bloom = .06f),
        print("Clay", "Earthy muted portrait", 0x160f0c, 0x93786a, 0xfff3dd, .74f, .26f, .12f),
        print("Cedar", "Warm forest shadows", 0x0b1612, 0x837c68, 0xfff5dc, 1.04f, .32f, .06f),
        print("Fern", "Fresh botanical greens", 0x051815, 0x758975, 0xf7ffe5, 1.18f, .18f),
        print("Reef", "Aqua coastal light", 0x01192b, 0x699097, 0xfafff7, 1.16f, .24f),
        print("Alpine", "Clear blue mountain air", 0x07121c, 0x798795, 0xf9fcff, 1.07f, .36f),
        print("Ochre", "Golden earth and sand", 0x1b130c, 0x987b56, 0xfff1cc, .98f, .15f, .11f),
        print("Honey", "Sunset amber glow", 0x21121a, 0xa68065, 0xffefc9, 1.10f, .22f, .08f, .14f),
        print("Ember", "Copper evening light", 0x170a12, 0x995f50, 0xffe6bf, 1.18f, .44f, .15f),
        print("Lilac", "Lavender twilight", 0x201734, 0x867997, 0xffefee, .93f, .16f, .09f, .09f),
        print("Metro", "Cool steel street print", 0x07121b, 0x707987, 0xfffcf4, .70f, .52f, .11f),
        print("Signal", "Vivid neon at night", 0x0c0920, 0x79688d, 0xffeff7, 1.32f, .31f, bloom = .17f),
        print("Indigo", "Deep blue night", 0x040829, 0x596887, 0xe7eeff, .83f, .48f, .08f),
        print("Velvet", "Plum shadows and amber light", 0x210f21, 0x805974, 0xffe3ce, .83f, .29f, .14f),
        print("Canvas", "Quiet daylight print", 0x0b0c0d, 0x868682, 0xfffef9, .98f, .08f),
        print("Studio", "Neutral crisp product color", 0x030403, 0x828282, 0xffffff, 1.05f, .27f),
        print("Frost", "High key winter whites", 0x192333, 0x929eab, 0xf3ffff, .65f, -.08f),
        print("Lunar", "Muted cinema teal", 0x031d21, 0x617c7b, 0xffecd4, .67f, .52f, .10f),
        print("Graphite", "Clean architectural gray", 0x060606, 0x7d7d7d, 0xfafafa, 0f, .44f),
        print("Chalk", "Soft monochrome portrait", 0x171717, 0x969696, 0xffffff, 0f, -.12f, .08f, red = .46f),
        print("Carbon", "Hard red-filter monochrome", 0x000000, 0x696969, 0xffffff, 0f, .75f, .16f, red = .62f, blue = .03f),
        print("Cyanotype", "Blue archival print", 0x041337, 0x3c739b, 0xeaf9fb, 0f, .32f, .09f, blue = .38f),
    )
}
