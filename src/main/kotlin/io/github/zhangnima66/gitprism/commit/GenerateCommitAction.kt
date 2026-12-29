package io.github.zhangnima66.gitprism.commit

import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.actionSystem.ex.CustomComponentAction
import com.intellij.openapi.actionSystem.impl.ActionButton
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.DumbAwareToggleAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.IconLoader
import com.intellij.openapi.vcs.VcsDataKeys
import com.intellij.openapi.vcs.changes.InclusionListener
import com.intellij.openapi.vcs.ui.CommitMessage
import com.intellij.ui.PopupHandler
import com.intellij.vcs.commit.CommitWorkflowUi
import kotlinx.coroutines.*
import java.awt.Component
import javax.swing.JComponent

class GenerateCommitAction : DumbAwareAction(), CustomComponentAction {
    override fun getActionUpdateThread() = ActionUpdateThread.EDT

    override fun update(e: AnActionEvent) {
        val ui = e.getData(VcsDataKeys.COMMIT_WORKFLOW_UI)
        val running = e.project?.getServiceIfCreated(CommitGeneration::class.java)?.running == true
        val profile = service<CommitSettings>().state.active()
        e.presentation.apply {
            isVisible = ui != null && e.project != null
            isEnabled = running || ui?.hasSelection() == true
            setText(if (running) "停止生成提交信息" else "生成提交信息 (${profile.name})", false)
            description = profile.label() + "　右键切换配置"
            icon = if (running) IconLoader.getIcon("/icons/stopCommit.svg", GenerateCommitAction::class.java) else templatePresentation.icon
        }
    }

    override fun createCustomComponent(presentation: Presentation, place: String): JComponent {
        val button = ActionButton(this, presentation, place, ActionToolbar.DEFAULT_MINIMUM_BUTTON_SIZE)
        button.addMouseListener(object : PopupHandler() {
            override fun invokePopup(component: Component, x: Int, y: Int) {
                val menu = ActionManager.getInstance().createActionPopupMenu("GitPrism.CommitProfiles", profileActions())
                menu.setTargetComponent(button)
                menu.component.show(button, x, y)
            }
        })
        return button
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val ui = e.getData(VcsDataKeys.COMMIT_WORKFLOW_UI) ?: return
        project.service<CommitGeneration>().toggle(ui)
    }
}

internal class SelectCommitProfileAction(profile: CommitProfile) : DumbAwareToggleAction() {
    private val id = profile.id

    init {
        templatePresentation.setText(profile.name, false)
        templatePresentation.keepPopupOnPerform = KeepPopupOnPerform.Never
    }

    override fun getActionUpdateThread() = ActionUpdateThread.EDT

    override fun isSelected(e: AnActionEvent) = service<CommitSettings>().state.activeId == id

    override fun setSelected(e: AnActionEvent, state: Boolean) {
        if (state) service<CommitSettings>().select(id)
    }

    override fun update(e: AnActionEvent) {
        super.update(e)
        e.presentation.isEnabled = e.project?.getServiceIfCreated(CommitGeneration::class.java)?.running != true
    }
}

private fun profileActions() = DefaultActionGroup().apply {
    for (profile in service<CommitSettings>().state.profiles) {
        add(SelectCommitProfileAction(profile))
    }
    addSeparator()
    add(object : DumbAwareAction("管理配置…") {
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
        override fun actionPerformed(e: AnActionEvent) {
            ShowSettingsUtil.getInstance().showSettingsDialog(e.project, CommitConfigurable::class.java)
        }
    })
}

@Service(Service.Level.PROJECT)
internal class CommitGeneration(private val project: Project, private val scope: CoroutineScope) {
    private var request: Job? = null
    val running get() = request?.isCompleted == false

    fun cancel() {
        request?.cancel()
    }

    fun toggle(ui: CommitWorkflowUi) {
        if (running) {
            cancel()
            return
        }
        if (!ui.hasSelection()) return
        val settings = service<CommitSettings>().state
        val profile = settings.active()
        val config = profile.config(settings.language)
        val editor = ui.commitMessageUi
        // CommitMessage.getText() 会裁掉末尾空白，流式 token 可能刚好以空格或换行结尾。
        fun text() = (editor as? CommitMessage)?.editorField?.document?.text ?: editor.text
        val draft = CommitDraft(text())
        request = scope.launch(Dispatchers.EDT, start = CoroutineStart.UNDISPATCHED) {
            val lifetime = Disposer.newCheckedDisposable(ui)
            val job = coroutineContext.job
            var listening = true
            Disposer.register(lifetime) { if (listening) job.cancel() }
            var finished = false
            try {
                ui.addInclusionListener(object : InclusionListener {
                    override fun inclusionChanged() = job.cancel()
                }, lifetime)
                val key = withContext(Dispatchers.IO) { PasswordSafeKeys.read(profile.keyName(), profile.lensKey).orEmpty() }
                if (key.isBlank() || config.model.isBlank()) throw CommitError("请先配置模型和 API Key。")
                val diff = ui.selectedDiff(project)
                if (!confirmDiffSize(diff.length, ::confirmLargeDiff)) return@launch
                ensureActive()
                val prompt = withContext(Dispatchers.Default) { config.prompt(diff) }
                withTimeout(90_000) {
                    generate(config, key, prompt).collect { token ->
                        ensureActive()
                        if (lifetime.isDisposed) throw CancellationException()
                        editor.text = draft.append(text(), token) ?: throw CancellationException()
                    }
                }
                ensureActive()
                if (!lifetime.isDisposed) draft.finish(text())?.let { editor.text = it }
                finished = true
            } catch (e: Exception) {
                ensureActive()
                if (!project.isDisposed && !lifetime.isDisposed) report(e.userMessage())
            } finally {
                if (!finished && !lifetime.isDisposed && !project.isDisposed) {
                    draft.restore(text())?.let { editor.text = it }
                }
                listening = false
                if (!lifetime.isDisposed) Disposer.dispose(lifetime)
            }
        }
    }

    private fun confirmLargeDiff(length: Int) = Messages.showOkCancelDialog(
        project,
        "已勾选的代码差异共 $length 个字符，超过 10 万字符。\n" +
            "发送完整差异可能增加费用和等待时间，也可能超出模型的上下文限制。是否继续？",
        "AI Commit · 确认发送大量变更",
        "继续发送",
        "取消",
        Messages.getWarningIcon(),
    ) == Messages.OK

    private fun report(message: String) {
        NotificationGroupManager.getInstance().getNotificationGroup("Git Prism")
            .createNotification("AI Commit", message, NotificationType.WARNING)
            .addAction(NotificationAction.createSimpleExpiring("打开设置") {
                ShowSettingsUtil.getInstance().showSettingsDialog(project, CommitConfigurable::class.java)
            }).notify(project)
    }
}
