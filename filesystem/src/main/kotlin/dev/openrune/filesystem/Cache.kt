package dev.openrune.filesystem

import java.nio.file.Path

internal typealias MapFactory = () -> MutableMap<Int, Int>

interface Cache {

    val versionTable: ByteArray

    fun indexCount(): Int

    fun exists(id : Int): Boolean

    fun createIndex(
        compressionType: Compression = Compression.GZIP,
        version: Int = 6,
        revision: Int = 0,
        named: Boolean = false,
        whirlpool: Boolean = false,
        lengths: Boolean = false,
        checksums: Boolean = false,
        writeReferenceTable: Boolean = true,
        id: Int = if (indices().isEmpty()) 0 else indexCount() + 1
    )

    fun indices(): IntArray

    fun sector(index: Int, archive: Int): ByteArray?

    fun archives(index: Int): IntArray

    fun archiveCount(index: Int): Int

    fun lastArchiveId(indexId: Int): Int

    fun archiveId(index: Int, hash: Int): Int

    fun archiveId(index: Int, name: String): Int = archiveId(index, name.hashCode())

    fun files(index: Int, archive: Int): IntArray

    fun fileCount(indexId: Int, archiveId: Int): Int

    fun lastFileId(indexId: Int, archive: Int): Int

    fun fileData(index: Int, archive: Int): Array<ByteArray?>? = fileData(index, archive, null)

    fun fileData(index: Int, archive: Int, xtea: IntArray?): Array<ByteArray?>?

    fun data(index: Int, archive: Int, file: Int = 0, xtea: IntArray? = null): ByteArray?

    fun data(index: Int, name: String, xtea: IntArray? = null) = data(index, archiveId(index, name), xtea = xtea)

    fun crc(index: Int): Int

    fun crc(index: Int, archive: Int): Int

    fun write(index: Int, archive: Int, file: Int, data: ByteArray, xteas: IntArray? = null)

    fun write(index: Int, archive: Int, data: ByteArray, xteas: IntArray? = null)

    fun write(index: Int, archive: String, data: ByteArray, xteas: IntArray? = null)

    fun remove(index: Int, archive: Int, file: Int): Unit =
        throw UnsupportedOperationException("remove is not supported by ${this::class.simpleName}")

    fun remove(index: Int, archive: Int): Unit =
        throw UnsupportedOperationException("remove is not supported by ${this::class.simpleName}")

    /**
     * Stores [sector] (a JS5 container plus its 2-byte version trailer) as the archive's sector without
     * recompressing it, and gives the reference table entry the container's CRC, the version and the single
     * file 0 - the way the cache library records a group it compressed itself.
     *
     * For copying a group out of a foreign cache whose compression this cache cannot produce (another
     * revision's LZMA, say) or whose payload must stay byte-exact because something else describes it.
     * The group is a single file, and reading it back through [data] would try to decompress it, so a
     * sector written this way is only meant to be served or read through [sector].
     *
     * Returns false when the archive already holds exactly this container.
     */
    fun writeSector(index: Int, archive: Int, sector: ByteArray): Boolean =
        throw UnsupportedOperationException("writeSector is not supported by ${this::class.simpleName}")

    /**
     * Writes one index's pending changes out, releasing the archives it was holding. Lets a task that
     * writes many archives bound its memory instead of keeping every one until [update].
     */
    fun flushIndex(index: Int) {}

    fun update(): Boolean

    fun close()

    companion object {

        fun load(location : Path): Cache {
            return FileCache.load(location.toFile().absolutePath)
        }

    }
}