package io.github.zhangnima66.gitprism.commit

import com.intellij.openapi.components.service
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.InputValidator
import com.intellij.openapi.ui.Messages
import com.intellij.platform.ide.progress.ModalTaskOwner
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPasswordField
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.*
import java.awt.BorderLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.GridLayout
import javax.swing.DefaultComboBoxModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.event.DocumentEvent

internal fun Exception.userMessage(): String = when (this) {
    is CommitError -> message.orEmpty()
    is TimeoutCancellationException, is java.net.http.HttpTimeoutException -> "AI 请求超时，请重试。"
    is CancellationException, is ProcessCanceledException -> throw this
    is java.io.IOException -> "无法连接 AI 服务，请检查服务地址和网络。"
    else -> "无法完成请求，请检查模型配置、凭证及服务响应。"
}

internal class CommitConfigurable : Configurable {
    private val settings get() = service<CommitSettings>()
    private val drafts = mutableListOf<ProfileDraft>()
    private val profiles = ComboBox<ProfileDraft>()
    private val remove = JButton("删除")
    private var initial = settings.state
    private var current = ProfileDraft(initial.active())
    private val provider = ComboBox(AiProvider.entries.toTypedArray())
    private val model = ComboBox<AiModel>()
    private val effort = ComboBox<ReasoningEffort>()
    private val protocol = ComboBox(Protocol.entries.toTypedArray())
    private val language = ComboBox(arrayOf("简体中文", "English", "繁體中文", "日本語"))
    // 首选宽度只取决于列数，长地址和密钥在输入框内滚动。
    private val url = JBTextField().apply { columns = 24 }
    private val key = JBPasswordField().apply { columns = 16 }
    private val forget = JBCheckBox("清除已保存的 Key")
    private val result = JBLabel()
    private var updating = false

    override fun getDisplayName() = "AI Commit"

    init {
        profiles.addActionListener {
            val next = profiles.selectedItem as? ProfileDraft
            if (!updating && next != null && next !== current) {
                capture()
                display(next)
            }
        }
        remove.addActionListener { deleteProfile() }
        provider.addActionListener {
            val next = provider.selectedItem as? AiProvider
            if (!updating && next != null && next != (model.selectedItem as? AiModel)?.provider) {
                val previous = config()
                val switched = previous.switchProvider(next)
                if (previous.baseUrl != switched.baseUrl || previous.protocol != switched.protocol) clearKeyInput()
                populate(switched)
            }
        }
        model.addActionListener {
            if (!updating) refreshEfforts()
        }
        protocol.addActionListener {
            if (!updating) {
                clearKeyInput()
                val vendor = provider.selectedItem as? AiProvider
                val api = protocol.selectedItem as Protocol
                if (vendor != null && Protocol.entries.any { vendor.officialUrl(it) == url.text }) {
                    url.text = vendor.officialUrl(api)
                }
                refreshEfforts()
            }
        }
        effort.addActionListener { result.text = "" }
        forget.addActionListener {
            key.isEnabled = !forget.isSelected
            if (forget.isSelected) key.text = ""
            result.text = ""
        }
        val listener = object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) {
                result.text = ""
                if (!updating && e.document === url.document) clearKeyInput()
            }
        }
        url.document.addDocumentListener(listener)
        key.document.addDocumentListener(listener)
    }

    private fun clearKeyInput() {
        forget.isSelected = false
        key.isEnabled = true
        key.text = ""
    }

    private fun editedProfile() = current.profile.copy(
        protocol = protocol.selectedItem as Protocol,
        baseUrl = url.text.trim(),
        model = (model.selectedItem as? AiModel)?.id ?: current.profile.model,
        effort = selectedEffort(),
    )

    private fun capture() {
        current.update(editedProfile())
        current.entered = String(key.password).trim()
        current.forget = forget.isSelected
    }

    private fun display(draft: ProfileDraft) {
        current = draft
        updating = true
        try {
            profiles.model = DefaultComboBoxModel(drafts.toTypedArray())
            profiles.selectedItem = draft
            remove.isEnabled = drafts.size > 1
            key.text = draft.entered
            forget.isSelected = draft.forget
            key.isEnabled = !draft.forget
            populate(draft.profile.config(language.selectedItem as String))
        } finally {
            updating = false
        }
    }

    private fun askName(title: String, suggestion: String, rename: Boolean = false): String? {
        val validator = object : InputValidator {
            override fun checkInput(inputString: String): Boolean {
                val name = inputString.trim()
                return name.isNotEmpty() && drafts.none {
                    (!rename || it !== current) && it.profile.name.equals(name, ignoreCase = true)
                }
            }
            override fun canClose(inputString: String) = checkInput(inputString)
        }
        return Messages.showInputDialog(profiles, "请输入不重复的配置名称", title, null, suggestion, validator)?.trim()
    }

    private fun addProfile(copy: Boolean) {
        val name = if (copy) askName("复制配置", current.profile.name + " 副本") else askName("新增配置", "")
        if (name == null) return
        capture()
        val draft = if (copy) current.duplicate(name) else ProfileDraft(CommitProfile(name = name))
        drafts.add(draft)
        display(draft)
    }

    private fun renameProfile() {
        val name = askName("重命名配置", current.profile.name, rename = true) ?: return
        capture()
        current.profile = current.profile.copy(name = name)
        display(current)
    }

    private fun deleteProfile() {
        if (drafts.size <= 1) return
        if (Messages.showOkCancelDialog(
                profiles, "应用设置后将删除「" + current.profile.name + "」及其密钥。",
                "删除配置", "删除", "取消", Messages.getWarningIcon(),
            ) != Messages.OK) return
        val index = drafts.indexOf(current)
        drafts.removeAt(index)
        display(drafts[index.coerceAtMost(drafts.lastIndex)])
    }

    override fun createComponent(): JPanel {
        key.emptyText.text = "留空沿用本配置在此接口的密钥"
        url.emptyText.text = "官方或中转服务的 API 地址"
        model.prototypeDisplayValue = AiModel.PRO
        effort.prototypeDisplayValue = ReasoningEffort.DEFAULT
        val form = JPanel(GridBagLayout())
        fun cell(component: JComponent, col: Int, row: Int, width: Int, gap: Int) {
            form.add(component, GridBagConstraints().apply {
                gridx = col
                gridy = row
                gridwidth = width
                weightx = if (width > 1) 0.0 else if (col == 1) 0.46 else 0.27
                fill = GridBagConstraints.HORIZONTAL
                insets = JBUI.insets(gap, if (col == 0) 0 else 12, 0, 0)
            })
        }
        fun field(label: String, input: JComponent, col: Int, row: Int, width: Int = 1) {
            cell(JBLabel(label).apply { labelFor = input }, col, row * 2, width, if (row == 0) 0 else 14)
            cell(input, col, row * 2 + 1, width, 4)
        }
        field("厂商", provider, 0, 0)
        field("模型", model, 1, 0)
        field("思考强度", effort, 2, 0)
        field("API 协议", protocol, 0, 1, 2)
        field("提交语言", language, 2, 1)
        field("Base URL", url, 0, 2, 3)
        field("API Key", key, 0, 3, 2)
        cell(forget, 2, 7, 1, 4)
        val actions = JPanel(BorderLayout(JBUI.scale(10), 0)).apply {
            add(JButton("测试连接").apply { addActionListener { testConnection() } }, BorderLayout.WEST)
            add(result, BorderLayout.CENTER)
        }
        cell(actions, 0, 8, 3, 16)
        val note = JBLabel("测试仅发送固定短句。生成时，模型服务会收到勾选的代码差异。")
        note.foreground = JBUI.CurrentTheme.ContextHelp.FOREGROUND
        cell(note, 0, 9, 3, 8)
        profiles.toolTipText = "应用后所有项目使用当前配置"
        language.toolTipText = "所有配置共用此提交语言"
        profiles.prototypeDisplayValue = ProfileDraft(CommitProfile(name = "当前配置名称"))
        val buttons = JPanel(GridLayout(1, 4, JBUI.scale(4), 0)).apply {
            add(JButton("新增").apply { addActionListener { addProfile(false) } })
            add(JButton("复制").apply { addActionListener { addProfile(true) } })
            add(JButton("重命名").apply { addActionListener { renameProfile() } })
            add(remove)
        }
        val selector = JPanel(BorderLayout(JBUI.scale(10), 0)).apply {
            add(JBLabel("当前配置").apply { labelFor = profiles }, BorderLayout.WEST)
            add(profiles, BorderLayout.CENTER)
            add(buttons, BorderLayout.EAST)
        }
        val content = JPanel(BorderLayout(0, JBUI.scale(16))).apply {
            add(selector, BorderLayout.NORTH)
            add(form, BorderLayout.CENTER)
        }
        return JPanel(BorderLayout()).apply { add(content, BorderLayout.NORTH) }
    }

    private fun refreshEfforts(preferred: ReasoningEffort = selectedEffort()) {
        val current = model.selectedItem as? AiModel
        val allowed = current?.efforts(protocol.selectedItem as Protocol) ?: listOf(ReasoningEffort.DEFAULT)
        effort.model = DefaultComboBoxModel(allowed.toTypedArray())
        effort.selectedItem = preferred.takeIf { it in allowed } ?: ReasoningEffort.DEFAULT
        effort.isEnabled = allowed.size > 1
        result.text = ""
    }

    private fun selectedEffort() = effort.selectedItem as? ReasoningEffort ?: ReasoningEffort.DEFAULT

    private fun populate(current: CommitConfig) {
        val wasUpdating = updating
        updating = true
        try {
            val selected = AiModel.find(current.model)
            provider.selectedItem = selected?.provider
            model.model = DefaultComboBoxModel(selected?.provider?.models.orEmpty().toTypedArray())
            model.selectedItem = selected
            model.isEnabled = selected != null
            protocol.selectedItem = current.protocol
            if (url.text != current.baseUrl) url.text = current.baseUrl
            refreshEfforts(current.effort)
            if (selected == null) result.text = "保留原模型 " + current.model + "，选择厂商可更换模型。"
        } finally {
            updating = wasUpdating
        }
    }

    private fun config() = editedProfile().config(language.selectedItem as String)

    private fun testConnection() {
        capture()
        val config = config()
        result.text = try {
            if (forget.isSelected) throw CommitError("请先取消清除 API Key。")
            runWithModalProgressBlocking(ModalTaskOwner.component(url), "测试 AI Commit 连接") {
                withTimeout(30_000) {
                    val secret = withContext(Dispatchers.IO) { current.resolveKey(PasswordSafeKeys) }
                    generate(config, secret, "Reply with only OK.").collect {}
                }
            }
            "连接成功，已收到模型回复。"
        } catch (e: Exception) {
            e.userMessage()
        }
    }

    override fun reset() {
        initial = settings.state
        drafts.clear()
        drafts.addAll(initial.profiles.map { ProfileDraft(it) })
        language.selectedItem = initial.language
        display(drafts.first { it.profile.id == initial.activeId })
    }

    override fun isModified(): Boolean {
        if (updating || drafts.isEmpty()) return false
        if (current.profile.id != initial.activeId || language.selectedItem != initial.language ||
            key.document.length > 0 || forget.isSelected) return true
        if (drafts.any { it !== current && (it.entered.isNotEmpty() || it.forget) }) return true
        return drafts.map { if (it === current) editedProfile() else it.profile } != initial.profiles
    }

    override fun apply() {
        if (!isModified()) return
        capture()
        val activeId = current.profile.id
        val selectedLanguage = language.selectedItem as String
        try {
            val saved = runWithModalProgressBlocking(ModalTaskOwner.component(key), "保存 AI Commit 配置") {
                withContext(Dispatchers.IO) {
                    saveProfiles(initial, drafts, activeId, selectedLanguage, PasswordSafeKeys)
                }
            }
            settings.save(saved)
            reset()
        } catch (e: Exception) {
            throw ConfigurationException(e.userMessage())
        }
    }

    override fun disposeUIResources() {
        key.text = ""
        drafts.forEach { it.entered = "" }
        drafts.clear()
        profiles.removeAllItems()
    }
}
