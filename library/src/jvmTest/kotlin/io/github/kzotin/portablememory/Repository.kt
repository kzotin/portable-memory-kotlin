package io.github.kzotin.portablememory

import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.SYSTEM

/** The shared conformance data in the repository. */
internal object Repository {
    val files: FileSystem = FileSystem.SYSTEM
    val root: Path = checkNotNull(System.getProperty("portablememory.root")).toPath()
    val fixtures: Path = root / "Conformance/fixtures"
    val vectors: Path = root / "Conformance/vectors"

    fun read(path: Path) = files.read(path) { readByteString() }
    fun text(path: Path): String = read(path).utf8()
    fun json(path: Path): Map<String, JsonValue> = checkNotNull(MemCodec.parse(text(path)).fields)
}
