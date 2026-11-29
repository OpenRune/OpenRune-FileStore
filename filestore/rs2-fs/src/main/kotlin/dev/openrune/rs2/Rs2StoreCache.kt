package dev.openrune.rs2

import dev.openrune.filesystem.Cache
import dev.openrune.filesystem.Compression
import io.netty.buffer.ByteBuf
import org.openrs2.cache.Js5Compression
import org.openrs2.cache.Store
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap

/**
 * Read-only [Cache] over an openrs2 [Store] - a whole cache of another revision, read as it is stored.
 *
 * [sector] answers the group's container exactly as the source cache holds it, which is what a byte-exact
 * copy ([Cache.writeSector]) needs: a container whose compression this revision cannot produce, or whose
 * CRC and file split something else already describes, survives the copy. [data] decodes a file the way the
 * source's own client would.
 *
 * Reads through [sector] are safe from several threads; [data] and the group listings are serialised on the
 * openrs2 cache, which keeps state per archive.
 */
class Rs2StoreCache(private val store: Store) : Cache {

    private val cache: org.openrs2.cache.Cache by lazy { org.openrs2.cache.Cache.open(store) }

    private val archiveIds: Set<Int> by lazy { store.list(Store.ARCHIVESET).toSet() }

    private val groupIds = ConcurrentHashMap<Int, IntArray>()

    override val versionTable: ByteArray by lazy { bytes(store.read(Store.ARCHIVESET, Store.ARCHIVESET)) }

    override fun indexCount(): Int = archiveIds.size

    override fun indices(): IntArray = archiveIds.sorted().toIntArray()

    override fun exists(id: Int): Boolean = id == Store.ARCHIVESET || id in archiveIds

    /**
     * Null when the source does not hold the group. Only a missing group is null: a request that fails for
     * any other reason is raised, so a copy is never quietly incomplete because the network blinked.
     */
    override fun sector(index: Int, archive: Int): ByteArray? =
        try {
            bytes(store.read(index, archive))
        } catch (absent: FileNotFoundException) {
            null
        }

    override fun archives(index: Int): IntArray = groupIds.computeIfAbsent(index) { archive ->
        synchronized(cache) { cache.list(archive).asSequence().map { group -> group.id }.toList() }
            .sorted()
            .toIntArray()
    }

    override fun archiveCount(index: Int): Int = archives(index).size

    override fun lastArchiveId(indexId: Int): Int = archives(indexId).lastOrNull() ?: -1

    override fun archiveId(index: Int, hash: Int): Int =
        synchronized(cache) { cache.list(index).asSequence().firstOrNull { it.nameHash == hash }?.id ?: -1 }

    override fun files(index: Int, archive: Int): IntArray =
        synchronized(cache) {
            runCatching { cache.list(index, archive).asSequence().map { it.id }.toList() }
                .getOrDefault(emptyList())
        }.sorted().toIntArray()

    override fun fileCount(indexId: Int, archiveId: Int): Int = files(indexId, archiveId).size

    override fun lastFileId(indexId: Int, archive: Int): Int = files(indexId, archive).lastOrNull() ?: -1

    override fun fileData(index: Int, archive: Int, xtea: IntArray?): Array<ByteArray?>? =
        files(index, archive).map { data(index, archive, it, xtea) }.toTypedArray()

    /** Null when the source does not hold it; any other failure is raised, as in [sector]. */
    override fun data(index: Int, archive: Int, file: Int, xtea: IntArray?): ByteArray? {
        // A reference table is a container of the archive set, not a group with files of its own.
        if (index == Store.ARCHIVESET) {
            val compressed = try {
                store.read(Store.ARCHIVESET, archive)
            } catch (absent: FileNotFoundException) {
                return null
            }
            return try {
                bytes(Js5Compression.uncompress(compressed))
            } finally {
                compressed.release()
            }
        }
        return synchronized(cache) {
            try {
                bytes(cache.read(index, archive, file))
            } catch (absent: FileNotFoundException) {
                null
            }
        }
    }

    override fun crc(index: Int): Int = unsupported("crc")

    override fun crc(index: Int, archive: Int): Int = unsupported("crc")

    override fun createIndex(
        compressionType: Compression,
        version: Int,
        revision: Int,
        named: Boolean,
        whirlpool: Boolean,
        lengths: Boolean,
        checksums: Boolean,
        writeReferenceTable: Boolean,
        id: Int,
    ): Unit = unsupported("createIndex")

    override fun write(index: Int, archive: Int, file: Int, data: ByteArray, xteas: IntArray?): Unit =
        unsupported("write")

    override fun write(index: Int, archive: Int, data: ByteArray, xteas: IntArray?): Unit = unsupported("write")

    override fun write(index: Int, archive: String, data: ByteArray, xteas: IntArray?): Unit = unsupported("write")

    override fun update(): Boolean = unsupported("update")

    override fun close() {
        runCatching { cache.close() }
        store.close()
    }

    private fun bytes(buf: ByteBuf): ByteArray =
        try {
            ByteArray(buf.readableBytes()).also { buf.getBytes(buf.readerIndex(), it) }
        } finally {
            buf.release()
        }

    private fun unsupported(what: String): Nothing =
        throw UnsupportedOperationException("$what is not supported by a read-only Rs2StoreCache")

    companion object {
        /** A cache of [archive.openrs2.org](https://archive.openrs2.org), fetched group by group on demand. */
        fun remote(id: Int, scope: String = "runescape"): Rs2StoreCache =
            Rs2StoreCache(OpenRs2ArchiveStore(scope, id))
    }
}
