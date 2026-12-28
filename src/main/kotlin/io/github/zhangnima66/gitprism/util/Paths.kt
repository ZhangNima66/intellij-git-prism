package io.github.zhangnima66.gitprism.util

import java.nio.file.Path
import java.nio.file.Files

fun Path.normalized(): Path = this.toAbsolutePath().normalize()

fun pathExists(path: Path): Boolean = runCatching { Files.exists(path) }.getOrDefault(false)

/** 解析符号链接后的真实路径（如 macOS 的 /tmp → /private/tmp)；失败时退化为 [normalized]。 */
fun Path.realOrNormalized(): Path = try { toRealPath() } catch (_: Exception) { normalized() }
