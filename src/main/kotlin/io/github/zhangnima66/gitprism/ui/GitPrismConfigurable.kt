package io.github.zhangnima66.gitprism.ui

import com.intellij.openapi.options.Configurable
import javax.swing.JComponent

// IDEA 根据 plugin.xml 中的 parentId 生成子页面导航。
internal class GitPrismConfigurable : Configurable {
    override fun getDisplayName() = "Git Prism"
    override fun createComponent(): JComponent? = null
    override fun isModified() = false
    override fun apply() = Unit
}
