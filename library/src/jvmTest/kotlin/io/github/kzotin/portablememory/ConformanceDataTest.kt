package io.github.kzotin.portablememory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Checks that the copied conformance data is complete before other tests use it. */
class ConformanceDataTest {
    @Test
    fun everyListedFileMatchesItsChecksum() {
        val lists = Repository.files.listRecursively(Repository.root / "Conformance").filter { it.name == "CHECKSUMS" }.toList()
        assertEquals(6, lists.size, "bundles with a CHECKSUMS file: $lists")
        for (list in lists) {
            val lines = Repository.text(list).lines().filter { it.isNotEmpty() }
            assertTrue(lines.isNotEmpty(), "$list is empty")
            for (line in lines) {
                val (hash, path) = line.split("  ", limit = 2)
                assertEquals(hash, Hashing.sha256Hex(Repository.read(list.parent!! / path)), "$list: $path")
            }
        }
    }
}
