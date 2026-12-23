package org.foxgirls.tenko.engine

import android.content.Context
import android.os.Handler
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioSink.AudioSinkConfig
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.MediaSource
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.ArrayList
import java.util.concurrent.ConcurrentHashMap

/**
 * Runs every decoded sample through [Dsp] before it reaches the Android audio output. It sits in front of
 * ExoPlayer's own sink, because that one skips custom processors for high-resolution output.
 */
@UnstableApi
class DspSink(sink: AudioSink, val dsp: Dsp, private val hiRes: Boolean) : ForwardingAudioSink(sink) {
  /** Level of each queued track, by the offset of its stream. Filled by the renderer. */
  val gains = ConcurrentHashMap<Long, () -> Double>()

  private var encoding = Format.NO_VALUE
  private var channels = 2
  private var floatOut = false
  private var active = false
  private var pending: ByteBuffer? = null
  private var output: ByteBuffer = ByteBuffer.allocateDirect(0)
  private var samples = FloatArray(0)
  private var seed = 0x2545F491

  private fun handles(format: Format) =
    format.sampleMimeType == MimeTypes.AUDIO_RAW && when (format.pcmEncoding) {
      C.ENCODING_PCM_16BIT, C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> true
      else -> false
    }

  override fun getFormatSupport(format: Format): Int {
    // Ask the decoders for float whenever the output is float too.
    if (hiRes && handles(format)) return AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
    return super.getFormatSupport(format)
  }

  override fun configure(audioSinkConfig: AudioSinkConfig) {
    val config = audioSinkConfig
    val f = config.format
    active = handles(f)
    if (!active) return super.configure(config)
    encoding = f.pcmEncoding
    channels = f.channelCount
    dsp.configure(f.sampleRate, f.channelCount)
    floatOut = hiRes && Util.isEncodingHighResolutionPcm(encoding)
    val out = f.buildUpon().setPcmEncoding(if (floatOut) C.ENCODING_PCM_FLOAT else C.ENCODING_PCM_16BIT).build()
    super.configure(
      AudioSinkConfig.Builder(out).setPreferredBufferSizeOverride(config.preferredBufferSizeOverride).setOutputChannelMapping(config.outputChannelMapping)
        .setTimeline(config.timeline).setMediaPeriodId(config.mediaPeriodId).build(),
    )
  }

  override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
    gains[outputStreamOffsetUs]?.let { dsp.startTrack(it()) }
    super.setOutputStreamOffsetUs(outputStreamOffsetUs)
  }

  override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
    if (!active) return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    val ready = pending ?: convert(buffer).also { pending = it }
    if (!super.handleBuffer(ready, presentationTimeUs, encodedAccessUnitCount)) return false
    buffer.position(buffer.limit())
    pending = null
    return true
  }

  private fun convert(buffer: ByteBuffer): ByteBuffer {
    val src = buffer.duplicate().order(ByteOrder.nativeOrder())
    val width = when (encoding) { C.ENCODING_PCM_16BIT -> 2; C.ENCODING_PCM_24BIT -> 3; else -> 4 }
    val n = src.remaining() / width
    if (samples.size < n) samples = FloatArray(n)
    val s = samples
    when (encoding) {
      C.ENCODING_PCM_16BIT -> for (i in 0 until n) s[i] = src.short / 32768f
      C.ENCODING_PCM_24BIT -> for (i in 0 until n) {
        val a = src.get().toInt() and 0xff
        val b = src.get().toInt() and 0xff
        s[i] = ((src.get().toInt() shl 16) or (b shl 8) or a) / 8388608f
      }
      C.ENCODING_PCM_32BIT -> for (i in 0 until n) s[i] = (src.int / 2147483648.0).toFloat()
      else -> for (i in 0 until n) s[i] = src.float
    }
    dsp.process(s, n / channels)
    val bytes = n * if (floatOut) 4 else 2
    if (output.capacity() < bytes) output = ByteBuffer.allocateDirect(bytes * 2).order(ByteOrder.nativeOrder())
    output.clear()
    if (floatOut) for (i in 0 until n) output.putFloat(s[i])
    else for (i in 0 until n) output.putShort((s[i] * 32767f + dither()).let { Math.round(it) }.coerceIn(-32768, 32767).toShort())
    output.flip()
    return output
  }

  /** Triangular noise of one step, so that quiet passages fade out instead of breaking up. */
  private fun dither(): Float {
    fun next(): Int { seed = seed xor (seed shl 13); seed = seed xor (seed ushr 17); seed = seed xor (seed shl 5); return seed }
    return (next() / 4294967296.0 + next() / 4294967296.0).toFloat()
  }

  private fun forget() { pending = null }
  override fun flush() { forget(); dsp.reset(); super.flush() }
  override fun reset() { forget(); gains.clear(); super.reset() }
}

/** Builds the audio renderer around [DspSink] and tells it the level of every track before it starts. */
@UnstableApi
class DspRenderers(
  context: Context,
  private val dsp: Dsp,
  private val hiRes: Boolean,
  private val gainOf: (Timeline, Int) -> Double,
) : DefaultRenderersFactory(context) {
  override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink =
    DspSink(
      DefaultAudioSink.Builder(context).setEnableFloatOutput(hiRes).setEnableAudioOutputPlaybackParameters(hiRes).build(),
      dsp, hiRes,
    )

  override fun buildAudioRenderers(
    context: Context,
    extensionRendererMode: Int,
    mediaCodecSelector: MediaCodecSelector,
    enableDecoderFallback: Boolean,
    audioSink: AudioSink,
    eventHandler: Handler,
    eventListener: AudioRendererEventListener,
    out: ArrayList<Renderer>,
  ) {
    val sink = audioSink as DspSink
    out.add(object : MediaCodecAudioRenderer(context, codecAdapterFactory, mediaCodecSelector, true, eventHandler, eventListener, sink) {
      override fun onStreamChanged(formats: Array<out Format>, startPositionUs: Long, offsetUs: Long, mediaPeriodId: MediaSource.MediaPeriodId) {
        val t = timeline
        val window = t.getIndexOfPeriod(mediaPeriodId.periodUid).let { if (it < 0) -1 else t.getPeriod(it, Timeline.Period()).windowIndex }
        sink.gains[offsetUs] = { if (window < 0) 0.0 else gainOf(t, window) }
        super.onStreamChanged(formats, startPositionUs, offsetUs, mediaPeriodId)
      }
    })
  }
}
