package io.github.kzotin.portablememory

import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.SYSTEM
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Checks that the copied conformance data is complete before other tests use it. */
class ConformanceDataTest {
    private val files = FileSystem.SYSTEM
    private val root = checkNotNull(System.getProperty("portablememory.root")).toPath()

    @Test
    fun everyListedFileMatchesItsChecksum() {
        val lists = files.listRecursively(root / "Conformance").filter { it.name == "CHECKSUMS" }.toList()
        assertEquals(6, lists.size, "bundles with a CHECKSUMS file: $lists")
        for (list in lists) {
            val lines = read(list).utf8().lines().filter { it.isNotEmpty() }
            assertTrue(lines.isNotEmpty(), "$list is empty")
            for (line in lines) {
                val (hash, path) = line.split("  ", limit = 2)
                assertEquals(hash, read(list.parent!! / path).sha256().hex(), "$list: $path")
            }
        }
    }

    private fun read(path: Path) = files.read(path) { readByteString() }
}
