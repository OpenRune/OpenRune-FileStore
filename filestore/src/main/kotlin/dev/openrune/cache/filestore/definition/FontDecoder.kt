package dev.openrune.cache.filestore.definition

import dev.openrune.cache.FONTS
import dev.openrune.cache.MODELS
import dev.openrune.cache.SPRITES
import dev.openrune.definition.codec.FontCodec
import dev.openrune.definition.codec.ModelCodec
import dev.openrune.definition.codec.SpriteCodec
import dev.openrune.definition.type.FontType
import dev.openrune.definition.type.model.MeshDecodingOption
import dev.openrune.definition.type.model.ModelType
import dev.openrune.filesystem.Cache
import dev.openrune.definition.util.decompressGzip
import io.netty.buffer.Unpooled

class FontDecoder(private val cache: Cache) {

    fun loadAllFonts(): MutableMap<Int, FontType> {
        val fonts = mutableMapOf<Int, FontType>()
        val spriteCodec = SpriteCodec()

        cache.archives(FONTS).forEach { archive ->
            val spriteData = cache.data(SPRITES, archive, 0, null) ?: return@forEach
            val sprites = spriteCodec.loadData(archive, spriteData).sprites

            val codec = FontCodec(
                IntArray(sprites.size) { sprites[it].offsetX },
                IntArray(sprites.size) { sprites[it].offsetY },
                IntArray(sprites.size) { sprites[it].width },
                IntArray(sprites.size) { sprites[it].height },
                sprites.firstOrNull()?.palette ?: intArrayOf(),
                Array(sprites.size) { sprites[it].raster }
            )

            val fontData = cache.data(FONTS, archive, 0, null) ?: return@forEach
            fonts[archive] = codec.loadData(archive,fontData)
        }

        return fonts
    }
}