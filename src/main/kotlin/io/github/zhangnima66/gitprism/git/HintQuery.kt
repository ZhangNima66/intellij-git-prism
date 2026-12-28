package io.github.zhangnima66.gitprism.git

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import git4idea.commands.Git
import git4idea.commands.GitCommand
import git4idea.commands.GitLineHandler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

// Keep Git4Idea's cancellation checks connected to the owning editor/project job.
internal suspend fun Project.hintQuery(
    root: VirtualFile,
    command: GitCommand,
    arguments: List<String>,
    input: (() -> ByteArray)? = null,
): List<String>? = withTimeoutOrNull(10_000) {
    withContext(Dispatchers.IO) {
        try {
            val handler = GitLineHandler(this@hintQuery, root, command)
            handler.setSilent(true)
            handler.setEnableInteractiveCallbacks(false)
            handler.addCustomEnvironmentVariable("GIT_NO_LAZY_FETCH", "1")
            handler.addParameters(arguments)
            if (input != null) {
                val bytes = input()
                handler.setInputProcessor { stream -> stream.use { it.write(bytes) } }
            }
            val result = Git.getInstance().runCommand(handler)
            result.output.takeIf { result.success() }
        } catch (e: ProcessCanceledException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.getInstance("io.github.zhangnima66.gitprism.git").debug("Git hint query failed", e)
            null
        }
    }
}
