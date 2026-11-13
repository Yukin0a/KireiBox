package com.kireibox.ui.home

import com.google.android.filament.Engine
import com.google.android.filament.Texture
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.sqrt

/** A small, prefiltered studio environment. Created once; no animated lights or screen blur. */
internal object FilamentShelfStudio {
    fun reflections(engine: Engine): Texture {
        val size = 32
        val bytesPerFace = size * size * 3 * 4
        val pixels = ByteBuffer.allocateDirect(bytesPerFace * 6).order(ByteOrder.nativeOrder())
        for (face in 0 until 6) {
            for (y in 0 until size) {
                for (x in 0 until size) {
                    val u = 2f * (x + .5f) / size - 1f
                    val v = 2f * (y + .5f) / size - 1f
                    val d = when (face) {
                        0 -> floatArrayOf(1f, -v, -u)
                        1 -> floatArrayOf(-1f, -v, u)
                        2 -> floatArrayOf(u, 1f, v)
                        3 -> floatArrayOf(u, -1f, -v)
                        4 -> floatArrayOf(u, -v, 1f)
                        else -> floatArrayOf(-u, -v, -1f)
                    }
                    val len = sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2])
                    val nx = d[0] / len
                    val ny = d[1] / len
                    val nz = d[2] / len
                    // Large white softbox and a restrained cool bounce card. Both have soft
                    // boundaries so highlights travel continuously across the turning jacket.
                    val key = exp(-((nx + .48f) * (nx + .48f) / .24f + (ny - .64f) * (ny - .64f) / .12f + (nz - .6f) * (nz - .6f) / .5f))
                    val bounce = exp(-((nx - .8f) * (nx - .8f) / .06f + ny * ny / .65f + (nz - .3f) * (nz - .3f) / .32f))
                    val base = .035f + .045f * (ny * .5f + .5f)
                    pixels.putFloat(base + key * 1.8f + bounce * .36f)
                    pixels.putFloat(base + key * 1.78f + bounce * .39f)
                    pixels.putFloat(base + key * 1.74f + bounce * .44f)
                }
            }
        }
        pixels.flip()
        val texture = Texture.Builder()
            .width(size).height(size).levels(0xff)
            .sampler(Texture.Sampler.SAMPLER_CUBEMAP)
            .format(Texture.InternalFormat.RGB16F)
            .build(engine)
        texture.generatePrefilterMipmap(
            engine,
            Texture.PixelBufferDescriptor(pixels, Texture.Format.RGB, Texture.Type.FLOAT),
            IntArray(6) { it * bytesPerFace },
            Texture.PrefilterOptions().apply { sampleCount = 64; mirror = false },
        )
        return texture
    }
}
