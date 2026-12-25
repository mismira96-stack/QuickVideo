package com.quickvideo.app.musicdetector

import android.content.res.AssetManager
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.max
import kotlin.math.sqrt

internal class Yamnet(
    assets: AssetManager,
    private val silenceRms: Float
) : AutoCloseable {

    companion object {
        const val SPEECH = 0
        const val WHISPER = 12
        const val SINGING = 24
        const val HUMMING = 32
        const val MUSIC = 132
        const val MUSIC_END = 276
        const val SILENCE = 494
    }

    private val interpreter: Interpreter
    val windowSize: Int
    private val input: ByteBuffer
    private val output: ByteBuffer

    init {
        val modelBuffer = assets.openFd("yamnet.tflite").use { afd ->
            FileInputStream(afd.fileDescriptor).use { fis ->
                fis.channel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.length)
            }
        }
        val opts = Interpreter.Options().setNumThreads(2)
        interpreter = Interpreter(modelBuffer, opts)
        try {
            val inTensor = interpreter.getInputTensor(0)
            val outTensor = interpreter.getOutputTensor(0)
            windowSize = inTensor.numElements()
            require(windowSize in 15_360..16_000 && inTensor.dataType() == DataType.FLOAT32)
            require(outTensor.numElements() == 521 && outTensor.dataType() == DataType.FLOAT32)
            input = ByteBuffer.allocateDirect(inTensor.numBytes()).order(ByteOrder.nativeOrder())
            output = ByteBuffer.allocateDirect(outTensor.numBytes()).order(ByteOrder.nativeOrder())
        } catch (t: Throwable) {
            interpreter.close()
            throw t
        }
    }

    fun score(samples: FloatArray, activeStart: Int, activeEnd: Int): FrameScores {
        var sumSq = 0.0
        for (i in activeStart until activeEnd) {
            val s = samples[i]
            sumSq += (s * s).toDouble()
        }
        val rms = if (activeEnd > activeStart) sqrt(sumSq / (activeEnd - activeStart).toDouble()) else 0.0
        if (rms < silenceRms.toDouble()) {
            return FrameScores(music = 0f, speech = 0f, silence = 1f, noise = 0f)
        }

        input.asFloatBuffer().put(samples)
        output.rewind()
        interpreter.run(input, output)
        output.rewind()
        val scores = output.asFloatBuffer()

        var music = scores.get(MUSIC)
        for (i in (MUSIC + 1)..MUSIC_END) {
            music = max(music, scores.get(i) * 0.85f)
        }

        var speech = 0f
        for (i in SPEECH..WHISPER) {
            speech = max(speech, scores.get(i))
        }

        var noise = 0f
        val capacity = scores.capacity()
        for (i in 0 until capacity) {
            if (i in SPEECH..WHISPER || i in SINGING..HUMMING || i in MUSIC..MUSIC_END || i == SILENCE) {
                continue
            }
            noise = max(noise, scores.get(i))
        }

        val silence = scores.get(SILENCE)
        return FrameScores(music = music, speech = speech, silence = silence, noise = noise)
    }

    override fun close() {
        interpreter.close()
    }
}
