package org.floodlight.replay.capture

import java.io.ByteArrayInputStream
import org.junit.Assert.*
import org.junit.Test

class JpegStreamTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    // A header segment holding a fake thumbnail, a scan with an escaped 0xFF and a restart mark, then the end.
    private val picture = bytes(0xFF, 0xD8, 0xFF, 0xE1, 0, 6, 0xFF, 0xD8, 0xFF, 0xD9, 0xFF, 0xDA, 0, 3, 1, 9, 0xFF, 0, 7, 0xFF, 0xD1, 5, 0xFF, 0xD9)

    @Test fun findsWholePicturesBetweenOtherBytes() {
        val stream = JpegStream(ByteArrayInputStream("--frame\r\nContent-Length: 24\r\n\r\n".toByteArray() + picture + "\r\n--frame\r\n".toByteArray() + picture + picture.copyOf(12)))
        assertArrayEquals(picture, stream.next()); assertArrayEquals(picture, stream.next()); assertNull("cut off", stream.next())
    }
    @Test fun refusesEndlessPictures() {
        val endless = bytes(0xFF, 0xD8, 0xFF, 0xDA, 0, 2) + ByteArray(500)
        assertThrows(IllegalStateException::class.java) { JpegStream(ByteArrayInputStream(endless), 100).next() }
    }
    @Test fun externalPicturesReachOnlyACurrentWillingSink() {
        val pipeline = LiveCapturePipeline(); val seen = mutableListOf<Long>(); var willing = true
        pipeline.setSink(object : LiveCapturePipeline.Sink {
            override fun wantsFrame() = willing
            override fun camera(generation: Long, captureNs: Long, rotation: Int, width: Int, height: Int, bgr: ByteArray) { seen.add(captureNs) }
            override fun audio(generation: Long, samples: ShortArray, count: Int, startFrame: Long, anchorFrame: Long, anchorNs: Long) = Unit
        })
        pipeline.cameraStart(3); pipeline.external(3, 10, 5, 1, 1, ByteArray(3)); assertTrue("off", seen.isEmpty())
        pipeline.setEnabled(true); assertTrue(pipeline.wantsExternal(3)); assertFalse(pipeline.wantsExternal(2))
        willing = false; assertFalse(pipeline.wantsExternal(3))
        pipeline.external(2, 10, 5, 1, 1, ByteArray(3)); pipeline.external(3, 10, 5, 2, 1, ByteArray(3)); assertTrue(seen.isEmpty())
        pipeline.external(3, 10, 5, 1, 1, ByteArray(3)); assertEquals(listOf(5L), seen)
    }
}
