package dev.openrune.cache

import com.displee.cache.CacheLibrary
import com.displee.compress.CompressionType
import com.github.michaelbull.logging.InlineLogger
import dev.openrune.filesystem.Cache
import dev.openrune.filesystem.Compression
import java.util.zip.CRC32

class CacheDelegate(val library: CacheLibrary) : Cache {

    constructor(directory: String) : this(timed(directory))

    override val versionTable: ByteArray = library.generateUkeys()

    override fun indexCount() = library.indices().size

    override fun exists(id : Int): Boolean = library.exists(id)

    override fun indices() = library.indices().map { it.id }.toIntArray()

    override fun sector(index: Int, archive: Int): ByteArray? {
        return if (index == 255) {
            library.index255
        } else {
            library.index(index)
        }?.readArchiveSector(archive)?.data
    }

    override fun archives(index: Int) = library.index(index).archiveIds()

    override fun archiveCount(index: Int) = library.index(index).archiveIds().size

    override fun lastArchiveId(indexId: Int) = library.index(indexId).last()?.id ?: -1

    override fun archiveId(index: Int, name: String) = library.index(index).archiveId(name)

    override fun archiveId(index: Int, hash: Int): Int {
        for (archive in library.index(index).archives()) {
            if (archive.hashName == hash) {
                return archive.id
            }
        }
        return -1
    }

    override fun files(index: Int, archive: Int) = library.index(index).archive(archive)?.fileIds() ?: IntArray(0)

    override fun fileCount(indexId: Int, archiveId: Int) = library.index(indexId).archive(archiveId)?.fileIds()?.size ?: 0

    override fun lastFileId(indexId: Int, archive: Int) = library.index(indexId).archive(archive)?.last()?.id ?: -1
    
    override fun fileData(
        index: Int,
        archive: Int,
        xtea: IntArray?
    ): Array<ByteArray?>? {
        return library.index(index).archive(archive, xtea)?.files()?.map { file -> file.data }?.toTypedArray()
    }

    override fun data(index: Int, archive: Int, file: Int, xtea: IntArray?) = library.data(index, archive, file, xtea)

    override fun data(index: Int, name: String, xtea: IntArray?) = library.data(index, name, xtea)

    override fun crc(index: Int): Int = library.index(index).crc

    override fun crc(index: Int, archive: Int): Int = library.index(index).archive(archive)?.crc?: -1

    override fun createIndex(
        compressionType: Compression,
        version: Int,
        revision: Int,
        named: Boolean,
        whirlpool: Boolean,
        lengths: Boolean,
        checksums: Boolean,
        writeReferenceTable: Boolean,
        id: Int
    ) {
        library.createIndex(
            CompressionType.valueOf(compressionType.name),
            version,
            revision,
            named,
            whirlpool,
            lengths,
            checksums,
            writeReferenceTable,
            id
        )
    }

    override fun write(index: Int, archive: Int, file: Int, data: ByteArray, xteas: IntArray?) {
        library.put(index, archive, file, data, xteas)
    }

    override fun write(index: Int, archive: Int, data: ByteArray, xteas: IntArray?) {
        library.put(index, archive, data, xteas)
    }

    override fun write(index: Int, archive: String, data: ByteArray, xteas: IntArray?) {
        library.put(index, archive, data, xteas)
    }

    override fun remove(index: Int, archive: Int, file: Int) {
        library.remove(index, archive, file)
    }

    override fun remove(index: Int, archive: Int) {
        library.remove(index, archive)
    }

    override fun writeSector(index: Int, archive: Int, sector: ByteArray): Boolean {
        require(sector.size >= MIN_SECTOR_SIZE) { "$index:$archive: ${sector.size} bytes is no container" }
        val containerSize = sector.size - VERSION_TRAILER_SIZE
        val type = sector[0].toInt() and 0xFF
        val length = ((sector[1].toInt() and 0xFF) shl 24) or ((sector[2].toInt() and 0xFF) shl 16) or
            ((sector[3].toInt() and 0xFF) shl 8) or (sector[4].toInt() and 0xFF)
        require((if (type == TYPE_NONE) UNCOMPRESSED_HEADER else COMPRESSED_HEADER) + length == containerSize) {
            "$index:$archive: container length $length does not match $containerSize bytes"
        }

        val crc = crc(sector, containerSize)
        val idx = library.index(index)
        val existing = idx.archive(archive, true)
        if (existing != null && existing.crc == crc && existing.fileIds().contentEquals(FILE_0) && !existing.flagged()) {
            return false
        }

        val entry = existing ?: idx.add(archive)
        val revision = if (existing == null) 0 else existing.revision + 1
        entry.clear()
        entry.add(0, ByteArray(0))
        entry.crc = crc
        entry.whirlpool = null
        entry.revision = revision
        entry.unFlag()
        idx.flag()
        // the caller's trailer replaced by this cache's revision, without touching their array
        val written = sector.copyOf()
        written[containerSize] = (revision ushr 8).toByte()
        written[containerSize + 1] = revision.toByte()
        // while a new archive is still marked new the sector is appended, else the existing chain is overwritten
        check(idx.writeArchiveSector(archive, written)) { "could not write $index:$archive" }
        entry.restore() // no data kept: the sector is the only copy
        return true
    }

    override fun flushIndex(index: Int) {
        if (!library.exists(index)) return
        library.index(index).apply {
            update()
            unCache()
        }
    }

    override fun update(): Boolean {
        library.update()
        return true
    }

    override fun close() {
        library.close()
    }

    companion object {
        private val logger = InlineLogger()

        /** CRC32 of the first [length] bytes, the value an index's reference table records for a group. */
        fun crc(sector: ByteArray, length: Int): Int =
            CRC32().apply { update(sector, 0, length) }.value.toInt()

        private const val VERSION_TRAILER_SIZE = 2
        private const val TYPE_NONE = 0
        private const val UNCOMPRESSED_HEADER = 5
        private const val COMPRESSED_HEADER = 9
        private const val MIN_SECTOR_SIZE = UNCOMPRESSED_HEADER + VERSION_TRAILER_SIZE
        private val FILE_0 = intArrayOf(0)

        private fun timed(directory: String): CacheLibrary {
            val start = System.currentTimeMillis()
            val library = CacheLibrary(directory)
            logger.info { "Cache read from $directory in ${System.currentTimeMillis() - start}ms" }
            return library
        }
    }
}