package io.github.zhangnima66.gitprism.diagnostics

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAwareAction
import io.github.zhangnima66.gitprism.service.GitPrismService

abstract class WorktreeDiagnosticsActionBase : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = e.project?.getServiceIfCreated(GitPrismService::class.java)?.canDiagnose() == true
    }
}

class WorktreeDiagnosticsAction : WorktreeDiagnosticsActionBase() {
    override fun actionPerformed(e: AnActionEvent) {
        e.project?.getService(GitPrismService::class.java)?.showDiagnostics(resync = false)
    }
}

class ResyncWorktreesAction : WorktreeDiagnosticsActionBase() {
    override fun actionPerformed(e: AnActionEvent) {
        e.project?.getService(GitPrismService::class.java)?.showDiagnostics(resync = true)
    }
}
