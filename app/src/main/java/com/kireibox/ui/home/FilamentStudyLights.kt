package com.kireibox.ui.home

import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The study's light, by time of day. Dark theme is always the night lamp; the light theme is
 * daylight through venetian blinds, warming to a low dusk sun in the early evening.
 */
internal enum class ShelfMood {
    NIGHT,
    DAY,
    DUSK,
    ;

    companion object {
        fun of(
            dark: Boolean,
            hour: Int,
        ): ShelfMood =
            when {
                dark -> NIGHT
                hour in 16..18 -> DUSK
                else -> DAY
            }
    }
}

/** Colours of the room per mood, shared by the 3D scene and the Compose overlays. */
internal class ShelfMoodLook(val mood: ShelfMood) {
    /** Wood of the bookcase: light and dark grain colours (sRGB). */
    val woodLight: Int
    val woodDark: Int

    /** Clear colour behind everything (sRGB). */
    val room: Int

    init {
        when (mood) {
            ShelfMood.NIGHT -> {
                woodLight = 0xFF5A3D2A.toInt()
                woodDark = 0xFF2A1A12.toInt()
                room = 0xFF0C0A09.toInt()
            }
            ShelfMood.DAY -> {
                woodLight = 0xFFE4D3B8.toInt()
                woodDark = 0xFFB89870.toInt()
                room = 0xFFE9E3D8.toInt()
            }
            ShelfMood.DUSK -> {
                woodLight = 0xFFC99E74.toInt()
                woodDark = 0xFF7A5236.toInt()
                room = 0xFF3A2A22.toInt()
            }
        }
    }
}

/**
 * Key, fill and rim lights plus image-based ambient for one mood, re-aimed every frame.
 *
 * - NIGHT: a warm desk lamp (shadow-casting spot) in front of and above the chosen book, so the
 *   book glides into its pool of light; the rest of the case falls into a soft dark, with a cool
 *   rim and a gentle fill so it never goes black.
 * - DAY: sun through venetian blinds — the stripes live in the materials (see the blinds GLSL in
 *   [FilamentShelfAssets]); a bright, airy fill.
 * - DUSK: a low orange sun, long shadows, the blinds stretched.
 *
 * Reflections come from a painted environment (a softbox, window or lamp behind the viewer) so
 * glossy jackets and foil show a real highlight that moves when the phone is tilted.
 */
internal class FilamentStudyLights(
    private val engine: Engine,
    private val scene: Scene,
    val mood: ShelfMood,
) {
    private val key = EntityManager.get().create()
    private val fill = EntityManager.get().create()
    private val rim = EntityManager.get().create()
    private val env: Texture
    val indirect: IndirectLight
    private val keyIntensity: Float
    private val ambientIntensity: Float
    private val sunDir: FloatArray

    /** Blind stripes (world space), for the materials. */
    val blindsStrength: Float
    val blindsAxis = normalize(1f, .1f, 0f)
    val blindsPeriod: Float
    val blindsShade: Float

    init {
        val lm = LightManager.Builder(if (mood == ShelfMood.NIGHT) LightManager.Type.FOCUSED_SPOT else LightManager.Type.SUN)
        val shadow =
            LightManager.ShadowOptions().apply {
                mapSize = 2048
                shadowCascades = 1
                constantBias = .6f
                normalBias = 1f
                stable = mood != ShelfMood.NIGHT
                screenSpaceContactShadows = true
                stepCount = 12
            }
        when (mood) {
            ShelfMood.NIGHT -> {
                sunDir = normalize(.3f, -.5f, -.8f)
                keyIntensity = 4.5e10f
                lm.color(1f, .78f, .55f)
                    .intensityCandela(keyIntensity)
                    .spotLightCone(.2f, .62f)
                    .falloff(2400f)
                    .position(0f, 0f, 0f)
                    .direction(sunDir[0], sunDir[1], sunDir[2])
            }
            ShelfMood.DAY -> {
                sunDir = normalize(.42f, -.58f, -.7f)
                keyIntensity = 74_000f
                lm.color(1f, .97f, .92f).intensity(keyIntensity).direction(sunDir[0], sunDir[1], sunDir[2]).sunAngularRadius(1.8f)
            }
            ShelfMood.DUSK -> {
                sunDir = normalize(.82f, -.3f, -.5f)
                keyIntensity = 66_000f
                lm.color(1f, .6f, .34f).intensity(keyIntensity).direction(sunDir[0], sunDir[1], sunDir[2]).sunAngularRadius(1.4f)
            }
        }
        lm.castShadows(true).shadowOptions(shadow).build(engine, key)
        scene.addEntity(key)

        val fillDir = normalize(-.45f, -.32f, -.83f)
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(
                if (mood == ShelfMood.DUSK) .8f else 1f,
                if (mood == ShelfMood.DUSK) .86f else .96f,
                1f,
            ).intensity(
                when (mood) {
                    ShelfMood.NIGHT -> 8_000f
                    ShelfMood.DAY -> 9_000f
                    ShelfMood.DUSK -> 7_000f
                },
            ).direction(fillDir[0], fillDir[1], fillDir[2])
            .castShadows(false)
            .build(engine, fill)
        scene.addEntity(fill)
        // Rim from behind and above: catches the heads of the books and the page edges.
        val rimDir = normalize(-.25f, -.55f, .8f)
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(if (mood == ShelfMood.NIGHT) .62f else 1f, if (mood == ShelfMood.NIGHT) .74f else .9f, 1f)
            .intensity(if (mood == ShelfMood.NIGHT) 14_000f else 6_000f)
            .direction(rimDir[0], rimDir[1], rimDir[2])
            .castShadows(false)
            .build(engine, rim)
        scene.addEntity(rim)

        val ambient =
            when (mood) {
                ShelfMood.NIGHT -> floatArrayOf(.62f, .62f, .7f)
                ShelfMood.DAY -> floatArrayOf(1f, .97f, .93f)
                ShelfMood.DUSK -> floatArrayOf(1f, .8f, .66f)
            }
        ambientIntensity =
            when (mood) {
                ShelfMood.NIGHT -> 12_000f
                ShelfMood.DAY -> 27_000f
                ShelfMood.DUSK -> 17_000f
            }
        val sh = FloatArray(27)
        for (c in 0 until 3) {
            sh[c] = ambient[c]
            sh[3 + c] = ambient[c] * .25f
            sh[6 + c] = ambient[c] * .45f
        }
        env = environment()
        indirect = IndirectLight.Builder().reflections(env).irradiance(3, sh).intensity(ambientIntensity).build(engine)
        scene.indirectLight = indirect

        blindsStrength =
            when (mood) {
                ShelfMood.NIGHT -> 0f
                ShelfMood.DAY -> 1f
                ShelfMood.DUSK -> .75f
            }
        blindsPeriod = if (mood == ShelfMood.DUSK) 48f else 36f
        blindsShade = if (mood == ShelfMood.DUSK) .56f else .64f
    }

    /**
     * Aims the lights for this frame.
     * [stage] is the world position of the chosen book; [intro] runs 0→1 once at cold start (the
     * lamp clicks on and flickers, the sun sweeps in); [tiltX]/[tiltY] (-1..1) swing the key light
     * so highlights glide across jackets and foil as the phone is tilted.
     */
    fun update(
        stage: FloatArray,
        intro: Float,
        tiltX: Float,
        tiltY: Float,
        timeSec: Float,
    ) {
        val lm = engine.lightManager
        val k = lm.getInstance(key)
        val on = introLight(intro)
        when (mood) {
            ShelfMood.NIGHT -> {
                // Lamp: front left, a little above the chosen book (world is y-up).
                val lx = stage[0] - LAMP_X - tiltX * 110f
                val ly = stage[1] + LAMP_Y + tiltY * 70f
                val lz = stage[2] + LAMP_Z
                lm.setPosition(k, lx, ly, lz)
                val d = normalize(stage[0] + 20f - lx, stage[1] - 70f - ly, stage[2] - 60f - lz)
                lm.setDirection(k, d[0], d[1], d[2])
                // A filament bulb is never perfectly steady.
                val breathe = 1f + .015f * sin(timeSec * 7.3f) * sin(timeSec * 2.1f)
                lm.setIntensityCandela(k, keyIntensity * on * breathe)
            }
            else -> {
                val a = tiltX * .22f
                val b = tiltY * .12f
                var x = sunDir[0] * cos(a) + sunDir[2] * sin(a)
                var z = -sunDir[0] * sin(a) + sunDir[2] * cos(a)
                var y = sunDir[1] * cos(b) - z * sin(b)
                z = sunDir[1] * sin(b) + z * cos(b)
                val n = normalize(x, y, z)
                x = n[0]
                y = n[1]
                z = n[2]
                lm.setDirection(k, x, y, z)
                lm.setIntensity(k, keyIntensity * on)
            }
        }
        indirect.setIntensity(ambientIntensity * (.35f + .65f * ShelfMotion.smooth(intro * 1.4f)))
        indirect.setRotation(rotationY(-tiltX * .5f))
    }

    /** The key light switching on during the opening: a lamp clicks, flickers and settles; the sun fades up. */
    private fun introLight(t: Float): Float {
        if (t >= 1f) return 1f
        if (mood != ShelfMood.NIGHT) return ShelfMotion.smoother((t - .05f) / .55f)
        return when {
            t < .1f -> 0f
            t < .14f -> .55f
            t < .19f -> .08f
            t < .24f -> .8f
            t < .28f -> .3f
            else -> .3f + .7f * ShelfMotion.smoother((t - .28f) / .3f)
        }
    }

    /** Blind stripes drift into place during the opening (a sweep of light across the spines). */
    fun blindsPhase(intro: Float): Float = (1f - ShelfMotion.smoother(intro)) * 2.4f

    fun applyBlinds(
        mi: MaterialInstance,
        intro: Float,
    ) {
        mi.setParameter("blinds", blindsStrength)
        mi.setParameter("blindsDir", sunDir[0], sunDir[1], sunDir[2])
        mi.setParameter("blindsAxis", blindsAxis[0], blindsAxis[1], blindsAxis[2])
        mi.setParameter("blindsPeriod", blindsPeriod)
        mi.setParameter("blindsPhase", blindsPhase(intro))
        mi.setParameter("blindsShade", blindsShade)
    }

    fun destroy() {
        for (e in intArrayOf(key, fill, rim)) {
            scene.removeEntity(e)
            engine.destroyEntity(e)
            EntityManager.get().destroy(e)
        }
        engine.destroyIndirectLight(indirect)
        engine.destroyTexture(env)
    }

    // ---------------------------------------------------------------- environment

    /** Radiance seen in direction (x, y, z), world y-up, the viewer looking down -z. */
    private fun radiance(
        x: Float,
        y: Float,
        z: Float,
        out: FloatArray,
    ) {
        val up = (y * .5f + .5f).coerceIn(0f, 1f)
        fun blob(
            dx: Float,
            dy: Float,
            dz: Float,
            inner: Float,
            outer: Float,
        ): Float {
            val n = normalize(dx, dy, dz)
            val c = x * n[0] + y * n[1] + z * n[2]
            return ShelfMotion.smooth((c - cos(outer)) / (cos(inner) - cos(outer)))
        }
        when (mood) {
            ShelfMood.NIGHT -> {
                val base = .02f + .03f * up
                // The lamp's shade, glowing, front left above; a dim warm wall reflection opposite.
                val lamp = blob(-.45f, .5f, .74f, .14f, .32f) * 14f
                val wall = blob(.6f, .1f, .8f, .3f, .9f) * .25f
                out[0] = base + lamp + wall
                out[1] = base * .95f + lamp * .72f + wall * .8f
                out[2] = base * 1.1f + lamp * .45f + wall * .6f
            }
            ShelfMood.DAY, ShelfMood.DUSK -> {
                val dusk = mood == ShelfMood.DUSK
                val base = if (dusk) .12f + .18f * up else .35f + .35f * up
                // A tall window behind the viewer, crossed by slats.
                val win = blob(if (dusk) -.75f else -.45f, if (dusk) .2f else .42f, .75f, .26f, .42f)
                val slat = if (((y * 18f) - floor(y * 18f)) < .62f) 1f else .25f
                val w = win * slat * (if (dusk) 7f else 6f)
                out[0] = base + w
                out[1] = base * (if (dusk) .86f else .98f) + w * (if (dusk) .66f else .98f)
                out[2] = base * (if (dusk) .74f else .95f) + w * (if (dusk) .42f else 1f)
            }
        }
    }

    private fun environment(): Texture {
        val n = 32
        val levels = floor(ln(n.toDouble()) / ln(2.0)).toInt() + 1
        val tex =
            Texture.Builder()
                .width(n)
                .height(n)
                .levels(levels)
                .sampler(Texture.Sampler.SAMPLER_CUBEMAP)
                .format(Texture.InternalFormat.RGBA16F)
                .usage(Texture.Usage.DEFAULT or Texture.Usage.BLIT_SRC or Texture.Usage.BLIT_DST)
                .build(engine)
        val faceBytes = n * n * 4 * 2
        val buf = ByteBuffer.allocateDirect(faceBytes * 6).order(ByteOrder.nativeOrder())
        val rgb = FloatArray(3)
        for (face in 0 until 6) {
            for (j in 0 until n) {
                for (i in 0 until n) {
                    val u = (i + .5f) / n * 2f - 1f
                    val v = (j + .5f) / n * 2f - 1f
                    val d =
                        when (face) {
                            0 -> floatArrayOf(1f, -v, -u)
                            1 -> floatArrayOf(-1f, -v, u)
                            2 -> floatArrayOf(u, 1f, v)
                            3 -> floatArrayOf(u, -1f, -v)
                            4 -> floatArrayOf(u, -v, 1f)
                            else -> floatArrayOf(-u, -v, -1f)
                        }
                    val nd = normalize(d[0], d[1], d[2])
                    radiance(nd[0], nd[1], nd[2], rgb)
                    buf.putShort(half(rgb[0]))
                    buf.putShort(half(rgb[1]))
                    buf.putShort(half(rgb[2]))
                    buf.putShort(half(1f))
                }
            }
        }
        buf.flip()
        val offsets = IntArray(6) { it * faceBytes }
        tex.setImage(engine, 0, Texture.PixelBufferDescriptor(buf, Texture.Format.RGBA, Texture.Type.HALF), offsets)
        tex.generateMipmaps(engine)
        return tex
    }

    companion object {
        /** Lamp offset from the stage (world, y up): left, above, in front. */
        const val LAMP_X = 140f
        const val LAMP_Y = 250f
        const val LAMP_Z = 380f

        fun normalize(
            x: Float,
            y: Float,
            z: Float,
        ): FloatArray {
            val l = sqrt(x * x + y * y + z * z).coerceAtLeast(1e-6f)
            return floatArrayOf(x / l, y / l, z / l)
        }

        private fun rotationY(a: Float): FloatArray {
            val c = cos(a)
            val s = sin(a)
            // Column-major 3x3.
            return floatArrayOf(c, 0f, -s, 0f, 1f, 0f, s, 0f, c)
        }

        /** IEEE 754 half from float (no denormals needed for these values). */
        fun half(f: Float): Short {
            val bits = java.lang.Float.floatToIntBits(f)
            val sign = (bits ushr 16) and 0x8000
            var exp = ((bits ushr 23) and 0xFF) - 127 + 15
            var mant = bits and 0x7FFFFF
            if (exp <= 0) return sign.toShort()
            if (exp >= 31) {
                exp = 31
                mant = 0
            }
            return (sign or (exp shl 10) or (mant ushr 13)).toShort()
        }
    }
}
