package com.autobridge.emulator.net

import com.autobridge.emulator.proto.Ch
import com.autobridge.emulator.proto.FrameReader
import com.autobridge.emulator.proto.Frames
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.DataInputStream
import java.net.ServerSocket
import java.net.Socket

class Tcp6LinkTest {
    @Test
    fun routesWritesByChannelAndFramesReads() {
        val servers = Tcp6Link.PORTS.keys.associateWith { ServerSocket(0) }
        val accepted = HashMap<Int, Socket>()
        val acceptor = Thread { for ((c, s) in servers) accepted[c] = s.accept() }.also { it.start() }
        val link = Tcp6Link.connect("127.0.0.1", servers.mapValues { it.value.localPort })
        acceptor.join(5000)
        assertEquals(6, accepted.size)

        // the car writes: outer header in one write, inner in another; the phone gets the bare inner on CMD
        val cmd = Frames.cmdInner(0x00018001, byteArrayOf(8, 4, 16, 2))
        val h = Frames.outerHeader(Ch.CMD, cmd.size)
        link.write(h, 0, h.size)
        link.write(cmd, 0, cmd.size)
        val got = ByteArray(cmd.size)
        DataInputStream(accepted[Ch.CMD]!!.getInputStream()).readFully(got)
        assertArrayEquals(cmd, got)

        // the phone writes split inner messages on VIDEO and TOUCH; the car reads outer frames
        val video = Frames.dataInner(0x00020001, ByteArray(3000) { it.toByte() })
        val vout = accepted[Ch.VIDEO]!!.getOutputStream()
        vout.write(video, 0, 100); vout.flush()
        Thread.sleep(50)
        vout.write(video, 100, video.size - 100); vout.flush()
        val reader = FrameReader()
        val frames = ArrayList<Pair<Int, ByteArray>>()
        val buf = ByteArray(1024)
        while (frames.isEmpty()) {
            val n = link.read(buf)
            reader.feed(buf, 0, n) { c, inner -> frames += c to inner }
        }
        assertEquals(Ch.VIDEO, frames[0].first)
        assertArrayEquals(video, frames[0].second)
        link.close()
        servers.values.forEach { it.close() }
    }

    @Test
    fun splitterHandlesManyMessagesInOneRead() {
        val a = Frames.cmdInner(1, byteArrayOf(1))
        val b = Frames.cmdInner(2, byteArrayOf(2, 3))
        val out = ArrayList<ByteArray>()
        val all = a + b + a.copyOf(3)
        InnerSplitter(Ch.TOUCH).feed(all, all.size) { out += it }
        assertEquals(2, out.size)
        assertArrayEquals(b, out[1])
    }
}
