package io.github.zhangnima66.gitprism.testing

import io.github.zhangnima66.gitprism.git.GitCommandResult
import io.github.zhangnima66.gitprism.git.GitCommandRunner
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

class RecordingRunner private constructor() : GitCommandRunner {
    private val expectations = mutableListOf<Triple<Path, List<String>, GitCommandResult>>()
    val calls = mutableListOf<Pair<Path, List<String>>>()

    companion object {
        fun create(): RecordingRunner = RecordingRunner()
    }

    fun expect(
        workDir: Path,
        args: List<String>,
        exitCode: Int,
        stdout: String,
        stderr: String = if (exitCode != 0) "error" else "",
    ): RecordingRunner {
        expectations += Triple(workDir, args, GitCommandResult(exitCode, stdout, stderr))
        return this
    }

    override fun run(workDirectory: Path, arguments: List<String>): GitCommandResult {
        calls += workDirectory to arguments
        val match = expectations.firstOrNull { it.first == workDirectory && it.second == arguments }
            ?: error("Unexpected call: $workDirectory $arguments")
        return match.third
    }
}

class SequenceRunner private constructor() : GitCommandRunner {
    private val responses = mutableListOf<Triple<Path, List<String>, Pair<Int, String>>>()
    private var index = 0

    companion object {
        fun create(): SequenceRunner = SequenceRunner()
    }

    fun expect(workDir: Path, args: List<String>, exitCode: Int, stdout: String): SequenceRunner {
        responses += Triple(workDir, args, exitCode to stdout)
        return this
    }

    override fun run(workDirectory: Path, arguments: List<String>): GitCommandResult {
        if (index < responses.size) {
            val (dir, args, codeAndOut) = responses[index]
            if (dir == workDirectory && args == arguments) {
                index++
                return GitCommandResult(codeAndOut.first, codeAndOut.second, "")
            }
        }
        error("Unexpected call: $workDirectory $arguments (expected: ${responses.getOrNull(index)})")
    }
}

fun linkWorktree(worktree: Path, commonDir: Path, name: String): Path {
    val gitDir = commonDir.resolve("worktrees").resolve(name).also { it.createDirectories() }
    worktree.resolve(".git").writeText("gitdir: $gitDir\n")
    gitDir.resolve("commondir").writeText("${commonDir.toAbsolutePath().normalize()}\n")
    gitDir.resolve("gitdir").writeText("${worktree.resolve(".git").toAbsolutePath().normalize()}\n")
    return gitDir
}
