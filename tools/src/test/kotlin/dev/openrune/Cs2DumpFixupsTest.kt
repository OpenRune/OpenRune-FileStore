package dev.openrune

import dev.openrune.cache.tools.cs2.Cs2DumpFixups
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * 243 started naming scripts with a leading `$` (`[clientscript,$pet_insurance_pets]`), which Neptune
 * cannot write at all: `IDENTIFIER` is `[a-zA-Z0-9_.:]+` and `$` is its own token, so the declaration
 * does not parse. The name is a debug name the compiled script does not carry, so dropping the `$` on
 * both the declaration and its callers leaves the emitted bytecode unchanged.
 */
class Cs2DumpFixupsTest {

    @TempDir
    lateinit var tempDir: File

    private fun pkg(vararg scripts: Pair<String, String>): File {
        val root = File(tempDir, "cs2").apply { mkdirs() }
        File(root, "script").mkdirs()
        File(root, ".prelude").mkdirs()
        for ((name, body) in scripts) {
            File(root, "script/$name").writeText(body)
        }
        return root
    }

    /** The prelude and commands.sym a bundle built before the 242 rename would carry. */
    private fun withPreRenameTables(root: File) {
        File(root, ".prelude/misc.cs2").writeText(
            """
            [command,seq_prefetch](seq ${'$'}x1)
            [command,getpreloadprogress]()(int)
            """.trimIndent() + "\n"
        )
        File(root, "symbols").mkdirs()
        File(root, "symbols/commands.sym").writeText("3154\tgetpreloadprogress\n3189\tseq_prefetch\n")
    }

    @Test
    fun `declares the 242 name for a renamed command`() {
        val root = pkg(
            "[clientscript,script10030].cs2" to "[clientscript,script10030]\npreload_keyframeset(xarth_death_01);\n"
        )
        withPreRenameTables(root)

        Cs2DumpFixups.apply(root)

        val prelude = File(root, ".prelude/misc.cs2").readText()
        assertEquals(true, prelude.contains("""[command,preload_keyframeset](seq ${'$'}x1)""")) { prelude }
        // The name zwyz publishes stays, so a dump from before the rename still resolves.
        assertEquals(true, prelude.contains("""[command,seq_prefetch](seq ${'$'}x1)""")) { prelude }

        // Same opcode, so the writer emits the same command either way.
        val symbols = File(root, "symbols/commands.sym").readLines()
        assertEquals(true, symbols.contains("3189\tpreload_keyframeset")) { symbols.toString() }
        assertEquals(true, symbols.contains("3189\tseq_prefetch")) { symbols.toString() }
    }

    @Test
    fun `renamed command declaration is idempotent`() {
        val root = pkg(
            "[clientscript,script10030].cs2" to "[clientscript,script10030]\npreload_keyframeset(xarth_death_01);\n"
        )
        withPreRenameTables(root)

        Cs2DumpFixups.apply(root)
        val preludeOnce = File(root, ".prelude/misc.cs2").readText()
        val symbolsOnce = File(root, "symbols/commands.sym").readText()
        Cs2DumpFixups.apply(root)

        assertEquals(preludeOnce, File(root, ".prelude/misc.cs2").readText())
        assertEquals(symbolsOnce, File(root, "symbols/commands.sym").readText())
        assertEquals(1, preludeOnce.split("[command,preload_keyframeset]").size - 1) { preludeOnce }
    }

    private fun script(root: File, name: String) = File(root, "script/$name").readText()

    /** A package holding one `$`-named script plus the caller that reaches it by hook string. */
    private fun withDollarScript(symbolLines: String = "6139\t[clientscript,${'$'}pet_insurance_pets_op]\n"): File {
        val root = pkg(
            "[clientscript,${'$'}pet_insurance_pets_op].cs2" to
                "[clientscript,${'$'}pet_insurance_pets_op](int ${'$'}int0)\nmes(\"hi\");\n",
            "[proc,pet_insurance_draw_pets].cs2" to
                "[proc,pet_insurance_draw_pets]\ncc_setonop(\"${'$'}pet_insurance_pets_op(event_op)\");\n",
        )
        File(root, "symbols").mkdirs()
        File(root, "symbols/clientscript.sym").writeText(symbolLines)
        return root
    }

    @Test
    fun `renames a script whose name starts with a dollar`() {
        val root = withDollarScript()

        Cs2DumpFixups.apply(root)

        val renamed = File(root, "script/[clientscript,pet_insurance_pets_op].cs2")
        assertEquals(true, renamed.isFile) { "renamed file should exist" }
        assertEquals(false, File(root, "script/[clientscript,${'$'}pet_insurance_pets_op].cs2").exists()) {
            "the dollar-named file should be gone"
        }
        assertEquals(true, renamed.readText().startsWith("[clientscript,pet_insurance_pets_op](")) { renamed.readText() }

        // The hook string that reaches it has to follow, or Neptune resolves neither side.
        val caller = script(root, "[proc,pet_insurance_draw_pets].cs2")
        assertEquals(true, caller.contains("""cc_setonop("pet_insurance_pets_op(event_op)")""")) { caller }

        val symbols = File(root, "symbols/clientscript.sym").readText()
        assertEquals("6139\t[clientscript,pet_insurance_pets_op]\n", symbols)
    }

    @Test
    fun `dollar rename is idempotent across installs`() {
        val root = withDollarScript()

        Cs2DumpFixups.apply(root)
        val once = script(root, "[clientscript,pet_insurance_pets_op].cs2")
        val symbolsOnce = File(root, "symbols/clientscript.sym").readText()
        Cs2DumpFixups.apply(root)

        assertEquals(once, script(root, "[clientscript,pet_insurance_pets_op].cs2"))
        assertEquals(symbolsOnce, File(root, "symbols/clientscript.sym").readText())
    }

    @Test
    fun `leaves a dollar name alone when the plain spelling is taken`() {
        val root = withDollarScript(
            "6139\t[clientscript,${'$'}pet_insurance_pets_op]\n6140\t[clientscript,pet_insurance_pets_op]\n"
        )
        val original = script(root, "[clientscript,${'$'}pet_insurance_pets_op].cs2")

        Cs2DumpFixups.apply(root)

        // Nothing here can tell which of the two a caller meant, so neither side is touched.
        assertEquals(original, script(root, "[clientscript,${'$'}pet_insurance_pets_op].cs2"))
        assertEquals(false, File(root, "script/[clientscript,pet_insurance_pets_op].cs2").exists())
    }

    @Test
    fun `leaves a package without dollar names alone`() {
        val name = "[clientscript,plain].cs2"
        val body = """
            [clientscript,plain]
            def_string ${'$'}s = "<str0=<${'$'}v>><str12=x> and <col=ff0000>red</col>";
        """.trimIndent()

        val root = pkg(name to body)
        Cs2DumpFixups.apply(root)

        // Numbered string slots used to be escaped here; Neptune parses them since the 0.0.9 merge.
        assertEquals(body, script(root, name))
    }
}
