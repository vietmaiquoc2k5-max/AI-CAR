package com.aidrive.yolo11sexperiment

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import java.io.File
import kotlin.math.roundToInt

/** Sequential decode with actual presentation timestamps and bounded publication rate. */
internal fun streamVideo(
    file: File,
    running: () -> Boolean,
    start: () -> Long,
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
        val colorStandard = if (format.containsKey(MediaFormat.KEY_COLOR_STANDARD))
            format.getInteger(MediaFormat.KEY_COLOR_STANDARD) else MediaFormat.COLOR_STANDARD_BT709
        val fullRange = format.containsKey(MediaFormat.KEY_COLOR_RANGE) &&
            format.getInteger(MediaFormat.KEY_COLOR_RANGE) == MediaFormat.COLOR_RANGE_FULL
        val redWeight = when (colorStandard) {
            MediaFormat.COLOR_STANDARD_BT709 -> 0.2126
            MediaFormat.COLOR_STANDARD_BT2020 -> 0.2627
            else -> 0.299
        }
        val blueWeight = when (colorStandard) {
            MediaFormat.COLOR_STANDARD_BT709 -> 0.0722
            MediaFormat.COLOR_STANDARD_BT2020 -> 0.0593
            else -> 0.114
        }
        val greenWeight = 1.0-redWeight-blueWeight
        val chromaGain = if (fullRange) 1.0 else 255.0/224.0
        val yGain = if (fullRange) 256 else (256.0*255/219).roundToInt()
        val yOffset = if (fullRange) 0 else 16
        val redChroma = (512*(1-redWeight)*chromaGain).roundToInt()
        val blueChroma = (512*(1-blueWeight)*chromaGain).roundToInt()
        val greenU = (-512*blueWeight*(1-blueWeight)/greenWeight*chromaGain).roundToInt()
        val greenV = (-512*redWeight*(1-redWeight)/greenWeight*chromaGain).roundToInt()
        android.util.Log.i("Signs642","decoder color_standard=$colorStandard full_range=$fullRange")
        val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec = decoder
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, 0x7f420888)
        decoder.configure(format, null, null, 0)
        decoder.start()
        val startedMs = start()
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
                                val luminance = (yBuffer.get(sy * planes[0].rowStride + sx * planes[0].pixelStride).toInt() and 255) - yOffset
                                val u = (uBuffer.get(sy/2 * planes[1].rowStride + sx/2 * planes[1].pixelStride).toInt() and 255) - 128
                                val v = (vBuffer.get(sy/2 * planes[2].rowStride + sx/2 * planes[2].pixelStride).toInt() and 255) - 128
                                val red = ((yGain*luminance+redChroma*v+128) shr 8).coerceIn(0,255)
                                val green = ((yGain*luminance+greenU*u+greenV*v+128) shr 8).coerceIn(0,255)
                                val blue = ((yGain*luminance+blueChroma*u+128) shr 8).coerceIn(0,255)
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


/** Random-seek control with the same output dimensions and media timeline. */
internal fun seekVideo(
    file: File,
    timestamps: List<Long>,
    running: () -> Boolean,
    start: () -> Long,
    publish: (Long, Bitmap, Double) -> Unit,
) {
    val retriever = android.media.MediaMetadataRetriever()
    try {
        retriever.setDataSource(file.path)
        val startedMs = start()
        var lastIndex = -1
        while (running()) {
            val playbackUs = (SystemClock.elapsedRealtime() - startedMs) * 1000
            val search = timestamps.binarySearch(playbackUs)
            val index = if (search >= 0) search else (-search - 2).coerceIn(0, timestamps.lastIndex)
            if (index != lastIndex) {
                val started = System.nanoTime()
                val bitmap = checkNotNull(retriever.getScaledFrameAtTime(
                    timestamps[index], android.media.MediaMetadataRetriever.OPTION_CLOSEST, 640, 360))
                publish(timestamps[index], bitmap, (System.nanoTime() - started) / 1e6)
                lastIndex = index
            }
            Thread.sleep(35)
        }
    } finally {
        retriever.release()
    }
}
