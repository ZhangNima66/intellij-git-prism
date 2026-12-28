package io.github.zhangnima66.gitprism.commit

internal fun hasSelection(changes: List<*>, newFiles: List<*>) = changes.isNotEmpty() || newFiles.isNotEmpty()

internal class CommitDraft(private val original: String) {
    private var generated = ""
    private var expected = original

    fun append(current: String, token: String): String? {
        if (current != expected) return null
        generated += token.replace("\r\n", "\n").replace('\r', '\n')
        expected = generated.trimStart()
        return expected
    }

    fun restore(current: String) = original.takeIf { current == expected && current != original }

    fun finish(current: String): String? {
        if (current != expected) return null
        return formatCommitMessage(generated)
    }
}
