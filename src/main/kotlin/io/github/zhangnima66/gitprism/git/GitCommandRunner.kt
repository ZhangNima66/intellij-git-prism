package io.github.zhangnima66.gitprism.git

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.openapi.project.Project
import git4idea.config.GitExecutableManager
import java.nio.charset.StandardCharsets
import java.nio.file.Path

data class GitCommandResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
)

fun interface GitCommandRunner {
    fun run(workDirectory: Path, arguments: List<String>): GitCommandResult
}

class GitOperationException(message: String) : RuntimeException(message)

class IntellijGitCommandRunner(private val project: Project) : GitCommandRunner {
    override fun run(workDirectory: Path, arguments: List<String>): GitCommandResult {
        val gitPath = GitExecutableManager.getInstance().getPathToGit(project).ifBlank { "git" }
        val commandLine = GeneralCommandLine(gitPath)
            .withWorkDirectory(workDirectory.toFile())
            .withParameters(arguments)
            .withCharset(StandardCharsets.UTF_8)
        val output = try {
            CapturingProcessHandler(commandLine).runProcess(COMMAND_TIMEOUT_MILLIS)
        } catch (error: ExecutionException) {
            throw GitOperationException(
                "Failed to execute git (dir: $workDirectory, args: ${arguments.joinToString(" ")}): ${error.message}",
            )
        }

        if (output.isTimeout) {
            throw GitOperationException("Git command timed out (dir: $workDirectory, args: ${arguments.joinToString(" ")})")
        }
        return GitCommandResult(output.exitCode, output.stdout, output.stderr)
    }

    private companion object {
        const val COMMAND_TIMEOUT_MILLIS = 30_000
    }
}
