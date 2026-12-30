package dev.openrune

import dev.openrune.cache.FONTS
import dev.openrune.cache.SPRITES
import dev.openrune.cache.filestore.definition.FontDecoder
import dev.openrune.definition.type.FontType
import dev.openrune.filesystem.Cache
import io.netty.buffer.Unpooled
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors

class FontDecoderTest {

    @Test
    fun `concurrent loads give the fonts a load alone gives`() {
        val alone = withCache { fonts(it) }
        assertTrue(alone.isNotEmpty())

        val start = CyclicBarrier(THREADS)
        val executor = Executors.newFixedThreadPool(THREADS)
        try {
            val loads = List(THREADS) {
                executor.submit {
                    withCache { cache ->
                        start.await()
                        assertEquals(alone, fonts(cache))
                    }
                }
            }
            loads.forEach { it.get() }
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `a font decodes over glyphs stored by row and by column`() {
        withCache { cache ->
            val font = FontDecoder(SingleFontCache(cache)).loadAllFonts().getValue(FONT)

            assertEquals(List(256) { it }, font.glyphAdvances.toList())
            assertEquals(12, font.ascent)
        }
    }

    private fun <T> withCache(read: (Cache) -> T): T {
        val cache = Cache.load(File("../data/cache").toPath())
        try {
            return read(cache)
        } finally {
            cache.close()
        }
    }

    private fun fonts(cache: Cache) = FontDecoder(cache).loadAllFonts().mapValues { (_, font) -> contents(font) }

    private fun contents(font: FontType): List<Any> = listOf(
        font.id,
        font.leftBearings.toList(),
        font.topBearings.toList(),
        font.widths.toList(),
        font.heights.toList(),
        font.pixels.map { it.toList() },
        font.glyphAdvances.toList(),
        font.ascent,
        font.maxAscent,
        font.maxDescent,
        font.kerning.toList(),
    )

    private class SingleFontCache(cache: Cache) : Cache by cache {

        override fun archives(index: Int) = if (index == FONTS) intArrayOf(FONT) else intArrayOf()

        override fun data(index: Int, archive: Int, file: Int, xtea: IntArray?): ByteArray? = when (index) {
            SPRITES -> sheet()
            FONTS -> ByteArray(257) { if (it < 256) it.toByte() else 12 }
            else -> null
        }

        private fun sheet(): ByteArray {
            val buffer = Unpooled.buffer()
            buffer.writeByte(0).writeBytes(byteArrayOf(1, 0, 0, 1, 1, 1))
            buffer.writeByte(1).writeBytes(byteArrayOf(1, 0, 0, 1, 1, 1))
            buffer.writeMedium(0xFFFFFF)
            buffer.writeShort(6).writeShort(6).writeByte(1)
            for (value in intArrayOf(1, 3, 2, 4, 2, 3, 3, 2)) {
                buffer.writeShort(value)
            }
            buffer.writeShort(2)
            return ByteArray(buffer.readableBytes()).also { buffer.readBytes(it) }
        }
    }

    private companion object {
        const val FONT = 7
        const val THREADS = 2
    }
}
