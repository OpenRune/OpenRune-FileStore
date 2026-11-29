package dev.openrune.cache.tools.tasks.impl.rs2

import com.github.michaelbull.logging.InlineLogger
import dev.openrune.cache.tools.TaskPriority
import dev.openrune.cache.tools.incremental.PackUnit
import dev.openrune.cache.tools.tasks.CacheTask
import dev.openrune.filesystem.Cache
import dev.openrune.rs2.Rs2StoreCache
import java.io.File
import java.security.MessageDigest
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

class Rs2Transfer(
    private val source: Rs2Source,
    private val rules: List<Rs2TransferRule>,
    /**
     * How many groups to read from the source ahead of the one being written, on that many threads. For a
     * source whose reads cost a network round trip ([Rs2Source.remote]) this is the difference between one
     * request at a time and a saturated link; 0 reads each group as it is written.
     */
    private val readAhead: Int = 0,
    /** Where the transfer sits among the build's tasks: before any task that reads what it copies. */
    override val priority: TaskPriority = TaskPriority.NORMAL,
) : CacheTask() {

    private val logger = InlineLogger()

    val indices: Map<String, Int> get() = resolved

    private val resolved = LinkedHashMap<String, Int>()

    override fun init(cache: Cache) {
        if (rules.isEmpty()) return

        resolved.clear()
        val from = source.open()
        try {
            val sourceFingerprint = fingerprint(from)
            val taken = mutableSetOf<Int>()
            rules.forEachIndexed { position, rule ->
                val targetIndex = resolveIndex(cache, rule, taken)
                resolved[rule.key] = targetIndex
                runRule(cache, from, rule, position, targetIndex, sourceFingerprint)
            }
        } finally {
            from.close()
        }
    }

    private fun resolveIndex(target: Cache, rule: Rs2TransferRule, taken: MutableSet<Int>): Int {
        if (rule.targetIndex != Rs2TransferRule.NEXT_FREE) {
            taken += rule.targetIndex
            return rule.targetIndex
        }
        var id = Rs2TransferRule.INDEX_FLOOR
        while (target.exists(id) || id in taken) id++
        taken += id
        return id
    }

    private fun runRule(
        target: Cache,
        from: Cache,
        rule: Rs2TransferRule,
        position: Int,
        targetIndex: Int,
        sourceFingerprint: String,
    ) {
        if (!rule.sourcePresent(from)) {
            logger.warn { "${rule.label}: not in source index ${rule.sourceIndex}, skipped" }
            return
        }

        val copies = rule.expand(from, targetIndex)
        if (copies.isEmpty()) {
            logger.warn { "${rule.label}: nothing matched in source index ${rule.sourceIndex}" }
            return
        }

        ensureIndex(target, rule, targetIndex)

        val signature = rule.signature()
        val units = copies.map { copy ->
            PackUnit(
                key = "$position|${copy.key()}",
                sources = emptyList(),
                label = copy.label(),
                fingerprint = "$sourceFingerprint|$signature|${copy.key()}",
            )
        }
        val ordinals = HashMap<String, Int>(copies.size)
        units.forEachIndexed { ordinal, unit -> ordinals[unit.key] = ordinal }

        val absent = mutableListOf<Rs2Copy>()
        Reader(from, copies, readAhead).use { reader ->
            incremental.run(
                task = this,
                scope = "${source.id}#$position",
                label = rule.label,
                cache = target,
                units = units,
            ) { packCache, unit ->
                val ordinal = ordinals.getValue(unit.key)
                val copy = copies[ordinal]
                val data = reader.read(ordinal)
                // A group the source index lists but does not hold: an openrs2 cache is collected, so it has
                // gaps. Nothing is written and the unit keeps no output, so it is retried when the source is.
                if (data == null) absent += copy else write(packCache, copy, data)
            }
        }
        target.flushIndex(targetIndex)
        if (absent.isNotEmpty()) {
            val examples = absent.take(ABSENT_EXAMPLES).joinToString { "${it.sourceIndex}/${it.sourceArchive}" }
            logger.warn { "${rule.label}: ${absent.size} groups are not in the source ($examples...)" }
        }
    }

    private fun ensureIndex(target: Cache, rule: Rs2TransferRule, targetIndex: Int) {
        if (target.exists(targetIndex)) return
        target.createIndex(
            compressionType = rule.newIndexCompression,
            named = rule.newIndexNamed,
            id = targetIndex,
        )
        logger.info { "${rule.label}: created index $targetIndex" }
    }

    private fun write(target: Cache, copy: Rs2Copy, data: ByteArray) {
        when (copy) {
            is Rs2Copy.File, is Rs2Copy.Container ->
                target.write(copy.targetIndex, copy.targetArchive, copy.targetFile, data)

            is Rs2Copy.Sector -> target.writeSector(copy.targetIndex, copy.targetArchive, data)
        }
    }

    private fun fingerprint(from: Cache): String {
        val table = runCatching { from.versionTable }.getOrNull()
        if (table == null || table.isEmpty()) {
            logger.warn { "Source ${source.id} has no version table; transfers will repack every build" }
            return "unversioned:${System.nanoTime()}"
        }
        return MessageDigest.getInstance("SHA-256").digest(table).joinToString("") { "%02x".format(it) }
    }

    /**
     * Reads the bytes a copy needs, up to [depth] copies ahead of the one asked for, on that many threads.
     * Copies are asked for by their position in the rule's list, which the writes follow, so the window only
     * ever moves forward; positions the incremental build skips are dropped as it passes them. A read that
     * fails is raised when its copy is written, not while it is read ahead.
     */
    private class Reader(
        private val from: Cache,
        private val copies: List<Rs2Copy>,
        private val depth: Int,
    ) : AutoCloseable {

        private val pool: ExecutorService? =
            if (depth <= 0) {
                null
            } else {
                Executors.newFixedThreadPool(depth) { task ->
                    Thread(task, "rs2-transfer-read").apply { isDaemon = true }
                }
            }

        private val pending = ConcurrentHashMap<Int, Future<Optional<ByteArray>>>()

        /** The copy's source bytes, or null when the source does not hold them. */
        fun read(position: Int): ByteArray? {
            val pool = this.pool ?: return read(copies[position])
            for (ahead in position until minOf(position + depth, copies.size)) {
                pending.computeIfAbsent(ahead) { at ->
                    pool.submit<Optional<ByteArray>> { Optional.ofNullable(read(copies[at])) }
                }
            }
            pending.keys.removeIf { it < position }
            val read = pending.remove(position) ?: return read(copies[position])
            return read.get().orElse(null)
        }

        private fun read(copy: Rs2Copy): ByteArray? = when (copy) {
            is Rs2Copy.File -> from.data(copy.sourceIndex, copy.sourceArchive, copy.sourceFile)
            is Rs2Copy.Container, is Rs2Copy.Sector -> from.sector(copy.sourceIndex, copy.sourceArchive)
        }

        override fun close() {
            pool?.shutdownNow()
        }
    }
}

private const val ABSENT_EXAMPLES = 5

class Rs2Source(val id: String, private val open: () -> Cache) {

    fun open(): Cache = open.invoke()

    companion object {
        fun local(directory: File): Rs2Source =
            Rs2Source(directory.absolutePath) { Cache.load(directory.toPath()) }

        /**
         * An archive.openrs2.org cache, read group by group over HTTP instead of downloaded whole
         * ([Rs2StoreCache]). Groups keep the containers that cache stores, so a [Rs2Payload.RAW] rule copies
         * them bit for bit, and every fetched group is kept on disk, so only the first build pays for it.
         */
        fun remote(id: Int, scope: String = "runescape"): Rs2Source =
            Rs2Source("openrs2:$scope:$id") { Rs2StoreCache.remote(id, scope) }
    }
}

sealed interface Rs2Copy {
    val sourceIndex: Int
    val sourceArchive: Int
    val targetIndex: Int
    val targetArchive: Int
    val targetFile: Int

    fun key(): String
    fun label(): String

    data class File(
        override val sourceIndex: Int,
        override val sourceArchive: Int,
        val sourceFile: Int,
        override val targetIndex: Int,
        override val targetArchive: Int,
        override val targetFile: Int,
    ) : Rs2Copy {
        override fun key() = "$sourceIndex:$sourceArchive:$sourceFile"
        override fun label() = "$sourceIndex/$sourceArchive/$sourceFile -> $targetIndex/$targetArchive/$targetFile"
    }

    data class Container(
        override val sourceIndex: Int,
        override val sourceArchive: Int,
        override val targetIndex: Int,
        override val targetArchive: Int,
        override val targetFile: Int,
    ) : Rs2Copy {
        override fun key() = "$sourceIndex:$sourceArchive:container"
        override fun label() = "$sourceIndex/$sourceArchive (container) -> $targetIndex/$targetArchive/$targetFile"
    }

    /** A container copied into the target's archive sector as it is; the target group is file 0 alone. */
    data class Sector(
        override val sourceIndex: Int,
        override val sourceArchive: Int,
        override val targetIndex: Int,
        override val targetArchive: Int,
    ) : Rs2Copy {
        override val targetFile: Int get() = 0

        override fun key() = "$sourceIndex:$sourceArchive:sector"
        override fun label() = "$sourceIndex/$sourceArchive (raw) -> $targetIndex/$targetArchive"
    }
}
