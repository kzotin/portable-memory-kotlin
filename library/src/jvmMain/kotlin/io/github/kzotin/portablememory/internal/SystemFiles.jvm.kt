package io.github.kzotin.portablememory.internal

import okio.FileSystem
import okio.SYSTEM

internal actual val systemFileSystem: FileSystem get() = FileSystem.SYSTEM
