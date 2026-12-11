package com.aidrive.yolo11sexperiment

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import java.io.File

/** Sequential decode with actual presentation timestamps and bounded publication rate. */
internal fun streamVideo(
    file: File,
    running: () -> Boolean,
    startedMs: Long,
    publish: (Long, Bitmap, Double) -> Unit,
) {
    val extractor = MediaExtractor()
    var codec: MediaCodec? = null
    try {
        extractor.setDataSource(file.path)
        val track = (0 until extractor.trackCount).first {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
        }
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec = decoder
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, 0x7f420888)
        decoder.configure(format, null, null, 0)
        decoder.start()
        val info = MediaCodec.BufferInfo()
        val pixels = IntArray(640 * 360)
        var ended = false
        var lastPublishedUs = -200_000L
        var lastSeekMs = startedMs
        while (running()) {
            val started = System.nanoTime()
            if (!ended) {
                val input = decoder.dequeueInputBuffer(0)
                if (input >= 0) {
                    val size = extractor.readSampleData(decoder.getInputBuffer(input)!!, 0)
                    if (size < 0) {
                        decoder.queueInputBuffer(input, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        ended = true
                    } else {
                        decoder.queueInputBuffer(input, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val output = decoder.dequeueOutputBuffer(info, 10_000)
            if (output < 0) continue
            var seekUs: Long? = null
            try {
                val decodeNs = System.nanoTime() - started
                val pts = info.presentationTimeUs
                val due = startedMs + pts / 1000
                while (running() && SystemClock.elapsedRealtime() < due) Thread.sleep(2)
                if (!running()) break
                val nowMs = SystemClock.elapsedRealtime()
                if (nowMs - due > 750 && nowMs-lastSeekMs > 1000) {
                    seekUs = (nowMs-startedMs)*1000
                }
                if (pts - lastPublishedUs >= 200_000 && info.size > 0 && SystemClock.elapsedRealtime() - due <= 750) {
                    val convertedAt = System.nanoTime()
                    val image = checkNotNull(decoder.getOutputImage(output))
                    image.use {
                        val crop = image.cropRect
                        val planes = image.planes
                        val yBuffer = planes[0].buffer
                        val uBuffer = planes[1].buffer
                        val vBuffer = planes[2].buffer
                        for (y in 0 until 360) {
                            val sy = crop.top + y * crop.height() / 360
                            for (x in 0 until 640) {
                                val sx = crop.left + x * crop.width() / 640
                                val luminance = (yBuffer.get(sy * planes[0].rowStride + sx * planes[0].pixelStride).toInt() and 255) - 16
                                val u = (uBuffer.get(sy/2 * planes[1].rowStride + sx/2 * planes[1].pixelStride).toInt() and 255) - 128
                                val v = (vBuffer.get(sy/2 * planes[2].rowStride + sx/2 * planes[2].pixelStride).toInt() and 255) - 128
                                val red = ((298*luminance+409*v+128) shr 8).coerceIn(0,255)
                                val green = ((298*luminance-100*u-208*v+128) shr 8).coerceIn(0,255)
                                val blue = ((298*luminance+516*u+128) shr 8).coerceIn(0,255)
                                pixels[y*640+x] = (255 shl 24) or (red shl 16) or (green shl 8) or blue
                            }
                        }
                    }
                    val bitmap = Bitmap.createBitmap(pixels,640,360,Bitmap.Config.ARGB_8888)
                    publish(pts, bitmap, (decodeNs + System.nanoTime()-convertedAt)/1e6)
                    lastPublishedUs = pts
                }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            } finally {
                decoder.releaseOutputBuffer(output, false)
            }
            seekUs?.let {
                decoder.flush()
                extractor.seekTo(it, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                ended = false
                lastSeekMs = SystemClock.elapsedRealtime()
            }
        }
    } finally {
        codec?.run { runCatching { stop() }; release() }
        extractor.release()
    }
}
