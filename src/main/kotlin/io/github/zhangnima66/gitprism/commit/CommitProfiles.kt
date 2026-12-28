package io.github.zhangnima66.gitprism.commit

import com.intellij.credentialStore.CredentialAttributes
import com.intellij.credentialStore.generateServiceName
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.openapi.components.*
import java.util.UUID

internal data class CommitProfile(
    var id: String = UUID.randomUUID().toString(),
    var name: String = "默认配置",
    var protocol: Protocol = Protocol.RESPONSES,
    var baseUrl: String = Protocol.RESPONSES.official,
    var model: String = AiModel.ASTRA.id,
    var effort: ReasoningEffort = ReasoningEffort.DEFAULT,
    var legacyKey: Boolean = false,
    var lensKey: Boolean = false,
) {
    fun config(language: String) = CommitConfig(protocol, baseUrl, model, language, effort)

    fun keyName(): String {
        val endpoint = config("").endpoint().toString()
        return if (legacyKey) endpoint else "$id@$endpoint"
    }

    fun label() = "$name  ·  " + (AiModel.find(model)?.toString() ?: model) + "  ·  $effort"
}

internal data class CommitProfiles(
    var profiles: List<CommitProfile> = emptyList(),
    var activeId: String = "",
    var language: String = "简体中文",
    // 只用于读取 0.5.x 的单配置 XML。旧版可能省略值为默认值的字段。
    var protocol: Protocol? = null,
    var baseUrl: String? = null,
    var model: String? = null,
    var effort: ReasoningEffort? = null,
) {
    fun active() = profiles.first { it.id == activeId }

    fun fromWorktreeLens(): CommitProfiles {
        val source = normalized()
        return source.copy(profiles = source.profiles.map { it.copy(lensKey = true) })
    }

    fun normalized(): CommitProfiles {
        if (profiles.isNotEmpty()) {
            return if (profiles.any { it.id == activeId }) this else copy(activeId = profiles.first().id)
        }
        val profile = if (model == null && protocol == null && baseUrl == null) CommitProfile() else CommitProfile(
            protocol = protocol ?: Protocol.CHAT,
            baseUrl = baseUrl ?: Protocol.CHAT.official,
            model = model ?: AiModel.ASTRA.id,
            effort = effort ?: ReasoningEffort.DEFAULT,
            legacyKey = true,
        )
        return CommitProfiles(listOf(profile), profile.id, language)
    }
}

@Service
@State(name = "WorktreeLensCommit", storages = [Storage("worktreeLensCommit.xml", roamingType = RoamingType.DISABLED)])
private class LensCommitSettings : SerializablePersistentStateComponent<CommitProfiles>(CommitProfiles())

@Service
@State(name = "GitPrismCommit", storages = [Storage("gitPrismCommit.xml", roamingType = RoamingType.DISABLED)])
internal class CommitSettings : SerializablePersistentStateComponent<CommitProfiles>(CommitProfiles().normalized()) {
    override fun loadState(state: CommitProfiles) = super.loadState(state.normalized())

    // 只在没有新配置时读取旧组件。保留旧文件和密钥，直到用户应用修改才复制凭证。
    override fun noStateLoaded() {
        val old = service<LensCommitSettings>().state
        if (old != CommitProfiles()) save(old.fromWorktreeLens())
    }

    fun save(profiles: CommitProfiles) {
        updateState { profiles }
    }

    fun select(id: String) {
        updateState { current ->
            if (current.profiles.any { it.id == id }) current.copy(activeId = id) else current
        }
    }
}

// 仅在 IO 线程访问 Password Safe。配置列表、菜单和持久化状态都不包含密钥。
internal interface ProfileKeys {
    fun read(key: String, lensKey: Boolean = false): String?
    fun write(key: String, value: String?)
}

internal object PasswordSafeKeys : ProfileKeys {
    private fun attributes(key: String, lensKey: Boolean = false) =
        CredentialAttributes(generateServiceName(if (lensKey) "Worktree Lens" else "Git Prism", key))

    override fun read(key: String, lensKey: Boolean) = PasswordSafe.instance.getPassword(attributes(key, lensKey))
    override fun write(key: String, value: String?) = PasswordSafe.instance.setPassword(attributes(key), value)
}

// 保存前保留每份表单的编辑内容。复制时只记录来源，避免打开设置就读取所有凭证。
internal class ProfileDraft(
    var profile: CommitProfile,
    private val source: CommitProfile = profile,
) {
    var entered = ""
    var forget = false

    override fun toString() = profile.name

    fun update(next: CommitProfile) {
        if (next.baseUrl != profile.baseUrl || next.protocol != profile.protocol) {
            entered = ""
            forget = false
        }
        profile = next
    }

    fun duplicate(name: String) = ProfileDraft(
        profile.copy(id = UUID.randomUUID().toString(), name = name, legacyKey = false, lensKey = false), source,
    ).also {
        it.entered = entered
        it.forget = forget
    }

    fun resolveKey(keys: ProfileKeys): String {
        if (forget) return ""
        if (entered.isNotBlank()) return entered.trim()
        if (profile.config("").endpoint() != source.config("").endpoint()) return ""
        return keys.read(source.keyName(), source.lensKey).orEmpty()
    }
}

internal fun saveProfiles(
    previous: CommitProfiles,
    drafts: List<ProfileDraft>,
    activeId: String,
    language: String,
    keys: ProfileKeys,
): CommitProfiles {
    val profiles = drafts.map { it.profile.copy(name = it.profile.name.trim(), legacyKey = false, lensKey = false) }
    if (profiles.none { it.id == activeId }) throw CommitError("请至少保留一份配置。")
    if (profiles.any { it.name.isBlank() } || profiles.distinctBy { it.name.lowercase() }.size != profiles.size) {
        throw CommitError("配置名称不能为空或重复。")
    }
    val targets = profiles.map { it.keyName() }
    val originals = previous.profiles.filterNot { it.lensKey }.map { it.keyName() }.toSet()
    // 先读取所有副本的来源，再更新或删除原配置。只切换当前配置时无需访问凭证。
    val changes = linkedMapOf<String, String?>()
    drafts.forEachIndexed { index, draft ->
        val target = targets[index]
        if (draft.forget || draft.entered.isNotBlank() || target !in originals) {
            changes[target] = draft.resolveKey(keys).ifBlank { null }
        }
    }
    for (removed in originals - targets.toSet()) changes[removed] = null
    val undo = linkedMapOf<String, String?>()
    try {
        for ((key, value) in changes) {
            val old = keys.read(key)
            if (value != old) {
                keys.write(key, value)
                undo[key] = old
            }
        }
    } catch (e: Exception) {
        for ((key, old) in undo) runCatching { keys.write(key, old) }.exceptionOrNull()?.let(e::addSuppressed)
        throw e
    }
    return CommitProfiles(profiles, activeId, language)
}
