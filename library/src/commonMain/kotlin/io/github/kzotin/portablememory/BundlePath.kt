package io.github.kzotin.portablememory

import okio.FileSystem
import okio.IOException
import okio.Path

/**
 * Checks the paths in a manifest. A bundle is untrusted input: a hostile manifest could name
 * a file outside the bundle, with `..`, an absolute path, or a symlink.
 */
public object BundlePath {
    /** Whether the text of [relativePath] stays in the bundle. It does not look at the files. */
    public fun isSafe(relativePath: String): Boolean {
        if (relativePath.isEmpty() || relativePath[0] == '/' || relativePath[0] == '~') return false
        // A backslash or a colon can start an absolute path on Windows.
        if ('\\' in relativePath || ':' in relativePath) return false
        return relativePath.split('/').none { it == "." || it == ".." }
    }

    /**
     * The path of a bundle file, or `null` when it is not safe: [isSafe] refuses the text, the
     * file is a symlink, or a symlink on the way leads out of [root].
     *
     * The file itself does not need to exist.
     */
    public fun safePath(relativePath: String, root: Path, fileSystem: FileSystem): Path? {
        if (!isSafe(relativePath)) return null
        val path = root / relativePath
        return try {
            if (fileSystem.metadataOrNull(path)?.symlinkTarget == null && staysInside(path, root, fileSystem)) path else null
        } catch (_: IOException) {
            null
        }
    }

    private fun staysInside(path: Path, root: Path, fileSystem: FileSystem): Boolean {
        if (fileSystem.metadataOrNull(root) == null) return true
        // Only a path that exists has a real path, so start at the closest folder that exists.
        val existing = generateSequence(path) { it.parent }.first { fileSystem.metadataOrNull(it) != null }
        val realRoot = fileSystem.canonicalize(root)
        val real = fileSystem.canonicalize(existing)
        return real.root == realRoot.root && real.segments.take(realRoot.segments.size) == realRoot.segments
    }
}
