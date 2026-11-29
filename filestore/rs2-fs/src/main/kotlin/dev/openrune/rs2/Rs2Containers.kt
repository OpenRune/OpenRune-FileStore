package dev.openrune.rs2

import io.netty.buffer.Unpooled
import org.openrs2.cache.Js5Compression

object Rs2Containers {

    /**
     * Decompresses a JS5 container of any type the format defines - including bzip2 (type 1), which RS3's own
     * caches use and which `flux.rs3.cache.Js5Container` cannot decode, since that module is built without
     * dependencies so the game client can link it. Trailing bytes after the payload, a cache sector's 2-byte
     * group version among them, are ignored.
     */
    fun decompress(container: ByteArray): ByteArray {
        val uncompressed = Js5Compression.uncompress(Unpooled.wrappedBuffer(container))
        return try {
            ByteArray(uncompressed.readableBytes()).also { uncompressed.getBytes(uncompressed.readerIndex(), it) }
        } finally {
            uncompressed.release()
        }
    }
}
