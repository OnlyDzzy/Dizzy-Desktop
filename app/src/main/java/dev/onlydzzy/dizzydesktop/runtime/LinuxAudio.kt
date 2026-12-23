package dev.onlydzzy.dizzydesktop.runtime

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** One private PulseAudio socket and stereo PCM pipe per Linux session. */
internal class LinuxAudio(private val server: Process, directory: File) : AutoCloseable {
    @Volatile private var closed = false
    private val reader = thread(name = "Dizzy PCM", isDaemon = true) {
        try {
            val fifo = File(directory, "pcm")
            while (!closed && server.isAlive && !fifo.exists()) Thread.sleep(25)
            if (closed) return@thread
            if (!server.isAlive) {
                Log.w("DizzyAudio", File(directory, "pulse.log").readText().takeLast(1200))
                return@thread
            }
            val descriptor = Os.open(fifo.path, OsConstants.O_RDONLY or OsConstants.O_NONBLOCK or OsConstants.O_NOFOLLOW, 0)
            try {
                check(OsConstants.S_ISFIFO(Os.fstat(descriptor).st_mode))
                stream(StructPollfd().apply { fd = descriptor; events = OsConstants.POLLIN.toShort() })
            } finally { Os.close(descriptor) }
        } catch (e: Exception) {
            if (!closed) Log.w("DizzyAudio", "PCM playback failed", e)
        }
    }

    private fun stream(pipe: StructPollfd) {
        val ports = arrayOf(pipe)
        val buffer = ByteArray(4096)
        var track: AudioTrack? = null
        var silentBytes = 0
        try {
            while (!closed && server.isAlive) {
                if (Os.poll(ports, 200) == 0) {
                    if (track?.playState == AudioTrack.PLAYSTATE_PLAYING) track.pause()
                    continue
                }
                if (pipe.revents.toInt() and OsConstants.POLLIN == 0) break
                val count = Os.read(pipe.fd, buffer, 0, buffer.size)
                if (count <= 0) break
                // Some clients keep an idle stream open. Pace digital silence
                // without keeping the Android mixer active indefinitely.
                if ((0 until count).all { buffer[it].toInt() == 0 }) {
                    silentBytes = (silentBytes + count).coerceAtMost(192000)
                    if (track == null || silentBytes >= 96000) {
                        if (track?.playState == AudioTrack.PLAYSTATE_PLAYING) track.pause()
                        Thread.sleep((count / 192L).coerceAtLeast(1))
                        continue
                    }
                } else silentBytes = 0
                if (track == null) {
                    track = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                        .setAudioFormat(AudioFormat.Builder().setSampleRate(48000)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                        .setBufferSizeInBytes(maxOf(16384, AudioTrack.getMinBufferSize(48000,
                            AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT))).build()
                }
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
                var offset = 0
                while (offset < count && !closed) {
                    val written = track.write(buffer, offset, count - offset)
                    check(written > 0) { "AudioTrack write failed ($written)" }
                    offset += written
                }
            }
        } finally { track?.release() }
    }

    override fun close() {
        closed = true
        server.destroy()
        if (!server.waitFor(1, TimeUnit.SECONDS)) server.destroyForcibly()
        reader.join(500)
    }
}
