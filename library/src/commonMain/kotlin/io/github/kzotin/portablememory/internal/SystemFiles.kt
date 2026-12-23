package io.github.kzotin.portablememory.internal

import okio.FileSystem

/** The file system of the device. Okio does not offer it in common code. */
internal expect val systemFileSystem: FileSystem
