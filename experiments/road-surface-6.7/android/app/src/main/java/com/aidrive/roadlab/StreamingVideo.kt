package com.aidrive.roadlab

import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import com.aidrive.assist.road.LatestFrameSlot
import com.aidrive.assist.road.PlaybackEpoch
import com.aidrive.assist.road.FrameDemand
import java.io.Closeable
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import kotlin.math.*

data class VideoFrame(val bitmap: Bitmap, val ptsMs: Long, val dueMs: Long, val session: Long)

/** Sequential decode, real-time PTS pacing, one pending frame. Never seeks to sample frames. */
class StreamingVideo(
    private val file: File,
    private val seekEverySeconds: Int,
    private val reset: (Long) -> Unit,
    private val failed: (Throwable) -> Unit,
) : Closeable {
    private val pool = ArrayBlockingQueue<Bitmap>(3)
    private val slot = LatestFrameSlot<VideoFrame> { recycle(it) }
    // 0 idle, 1 requested, 2 converting. Polling during conversion cannot request a
    // second old frame that would sit in the slot throughout the next inference.
    private val requested = FrameDemand()
    @Volatile private var stopping = false
    @Volatile var decoded = 0L; private set
    @Volatile var skipped = 0L; private set
    @Volatile var resets = 0L; private set
    val replaced get() = slot.replaced
    private val thread = Thread({ decode() }, "road-mp4-decoder")
    fun start() = thread.start()
    fun take(): VideoFrame? = slot.take().also { if(it==null) requested.request() }
    fun recycle(frame: VideoFrame) {
        check(pool.offer(frame.bitmap)) { "Video bitmap ownership violation" }
    }

    private fun decode() {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.path)
            val track = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            }
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val rotation = if(format.containsKey(MediaFormat.KEY_ROTATION)) format.getInteger(MediaFormat.KEY_ROTATION) else 0
            require(rotation in listOf(0,90,180,270))
            // Image planes are converted explicitly; codec must not apply a second rotation.
            format.setInteger(MediaFormat.KEY_ROTATION, 0)
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            val decoder = MediaCodec.createDecoderByType(checkNotNull(format.getString(MediaFormat.KEY_MIME)))
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            val info = MediaCodec.BufferInfo()
            var inputEnded = false
            var generation = 1L
            var epoch = PlaybackEpoch(SystemClock.elapsedRealtime())
            var segmentStarted = epoch.elapsedMs
            var lastOffered = Long.MIN_VALUE
            var pixels = IntArray(0)
            reset(generation)
            while(!stopping) {
                val now = SystemClock.elapsedRealtime()
                if(seekEverySeconds > 0 && now-segmentStarted >= seekEverySeconds*1000L) {
                    val durationMs = if(format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION)/1000 else 0
                    val target = if(durationMs > 0) (generation*20000) % durationMs else 0L
                    decoder.flush(); extractor.seekTo(target*1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    inputEnded=false; generation++; resets++; epoch=PlaybackEpoch(now,target); segmentStarted=now
                    lastOffered=Long.MIN_VALUE; reset(generation)
                }
                if(!inputEnded) {
                    val index = decoder.dequeueInputBuffer(10000)
                    if(index >= 0) {
                        val buffer = checkNotNull(decoder.getInputBuffer(index))
                        val size = extractor.readSampleData(buffer, 0)
                        if(size < 0) {
                            decoder.queueInputBuffer(index,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputEnded=true
                        } else {
                            decoder.queueInputBuffer(index,0,size,extractor.sampleTime,0); extractor.advance()
                        }
                    }
                }
                val index = decoder.dequeueOutputBuffer(info,10000)
                if(index < 0) continue
                try {
                    if(info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        decoder.flush(); extractor.seekTo(0,MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                        inputEnded=false; generation++; resets++; epoch=PlaybackEpoch(SystemClock.elapsedRealtime()); segmentStarted=epoch.elapsedMs
                        lastOffered=Long.MIN_VALUE; reset(generation); continue
                    }
                    if(info.size <= 0) continue
                    decoded++
                    val pts = info.presentationTimeUs/1000
                    val due = epoch.deadline(pts)
                    if(epoch.isBeforeSeek(pts)) {skipped++;continue}
                    while(!stopping && due > SystemClock.elapsedRealtime()) {
                        Thread.sleep(min(10L,due-SystemClock.elapsedRealtime()).coerceAtLeast(1L))
                    }
                    val age = SystemClock.elapsedRealtime()-due
                    if(stopping || age !in 0..1500 || (lastOffered!=Long.MIN_VALUE && pts-lastOffered < 200)) { skipped++; continue }
                    // Decode keeps advancing; RGB conversion happens only when the inference owner
                    // asks for its next frame. Do not spend CPU converting discarded 1080p frames.
                    if(!requested.begin()) {skipped++;continue}
                    val image = checkNotNull(decoder.getOutputImage(index)) { "Decoder exposes no YUV image" }
                    try { image.use {
                        val crop = image.cropRect
                        val swapped = rotation in listOf(90,270)
                        val uprightW = if(swapped) crop.height() else crop.width()
                        val uprightH = if(swapped) crop.width() else crop.height()
                        val scale = min(1f,min(640f/uprightW,384f/uprightH))
                        val width=max(1,(uprightW*scale).roundToInt()); val height=max(1,(uprightH*scale).roundToInt())
                        if(pixels.isEmpty()) {
                            pixels=IntArray(width*height)
                            repeat(3) { pool.add(Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)) }
                        }
                        // Dynamic resolution is rejected instead of stretching a stale pooled buffer.
                        check(pixels.size==width*height)
                        val bitmap=pool.poll()
                        if(bitmap==null) {skipped++;return@use}
                        try {
                            yuvToPixels(image,rotation,width,height,pixels)
                            bitmap.setPixels(pixels,0,width,0,0,width,height)
                            slot.offer(VideoFrame(bitmap,pts,due,generation));lastOffered=pts
                        } catch(e:Throwable) { pool.offer(bitmap); throw e }
                    } } finally {requested.complete()}
                } finally {
                    // flush() invalidates output indices at EOF; there is nothing left to release.
                    if(info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM == 0) decoder.releaseOutputBuffer(index,false)
                }
            }
        } catch(e:Throwable) { if(!stopping) failed(e) }
        finally { try {codec?.stop()} finally {codec?.release();extractor.release()} }
    }

    private fun yuvToPixels(image: Image, rotation: Int, width: Int, height: Int, pixels: IntArray) {
        val crop=image.cropRect; val p=image.planes
        val buffers=p.map {it.buffer.duplicate()}; val origin=buffers.map {it.position()}
        val uw=if(rotation in listOf(90,270)) crop.height() else crop.width()
        val uh=if(rotation in listOf(90,270)) crop.width() else crop.height()
        for(y in 0 until height) for(x in 0 until width) {
            val ux=(x+.5f)*uw/width; val uy=(y+.5f)*uh/height
            val rx: Int; val ry: Int
            when(rotation) {
                90 -> {rx=uy.toInt(); ry=crop.height()-1-ux.toInt()}
                180 -> {rx=crop.width()-1-ux.toInt(); ry=crop.height()-1-uy.toInt()}
                270 -> {rx=crop.width()-1-uy.toInt(); ry=ux.toInt()}
                else -> {rx=ux.toInt();ry=uy.toInt()}
            }
            val sx=rx+crop.left; val sy=ry+crop.top
            val l=((buffers[0].get(origin[0]+sy*p[0].rowStride+sx*p[0].pixelStride).toInt() and 255)-16).coerceAtLeast(0)
            val u=(buffers[1].get(origin[1]+sy/2*p[1].rowStride+sx/2*p[1].pixelStride).toInt() and 255)-128
            val v=(buffers[2].get(origin[2]+sy/2*p[2].rowStride+sx/2*p[2].pixelStride).toInt() and 255)-128
            val r=((1192*l+1634*v) shr 10).coerceIn(0,255)
            val g=((1192*l-833*v-400*u) shr 10).coerceIn(0,255)
            val b=((1192*l+2066*u) shr 10).coerceIn(0,255)
            pixels[y*width+x]=(-0x1000000) or (r shl 16) or (g shl 8) or b
        }
    }

    override fun close() {
        stopping=true
        thread.join(5000)
        check(!thread.isAlive) {"Video decoder failed to stop"}
        slot.close()
        while(true) (pool.poll() ?: break).recycle()
    }
}
