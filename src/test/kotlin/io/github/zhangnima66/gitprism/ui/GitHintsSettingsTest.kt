package io.github.zhangnima66.gitprism.ui

import com.intellij.openapi.options.ConfigurationException
import com.intellij.util.ui.UIUtil
import io.github.zhangnima66.gitprism.branch.MergeTarget
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JTextField
import javax.swing.SwingUtilities
import kotlin.test.*

class GitHintsSettingsTest {
    private val app = mutableMapOf<String, String>()
    private val project = mutableMapOf<String, String>()

    private fun read() = GitHintOptions.read(app::get, project::get)

    private fun save(options: GitHintOptions) {
        options.save(app::put) { key, value ->
            if (value == null) project.remove(key) else project[key] = value
        }
    }

    @Test
    fun settingsWithoutAnOpenProjectOnlyEditTheDefaults() {
        SwingUtilities.invokeAndWait {
            val panel = GitHintsPanel(forProject = false)
            panel.display(GitHintOptions(defaultBase = MergeTarget("release/1.0", false)))
            val controls = UIUtil.uiTraverser(panel).toList()
            assertEquals(1, controls.filterIsInstance<JComboBox<*>>().size)
            assertFalse(controls.filterIsInstance<JCheckBox>().any { it.text.contains("当前项目") })
            assertNull(panel.options().projectBase)
            assertEquals(MergeTarget("release/1.0", false), panel.options().activeBase)
        }
    }

    @Test
    fun projectEditorStartsWithTheDefaultsAndOnlyAppliesWhenVisible() {
        SwingUtilities.invokeAndWait {
            val panel = GitHintsPanel(forProject = true)
            panel.display(GitHintOptions())
            val controls = UIUtil.uiTraverser(panel).toList()
            val follow = controls.filterIsInstance<JCheckBox>().single { it.text == "当前项目跟随默认设置" }
            val choices = controls.filterIsInstance<JComboBox<*>>()
            val remote = controls.filterIsInstance<JCheckBox>().filter { it.text.startsWith("优先使用") }
            assertTrue(follow.isSelected)
            choices.first().selectedItem = "main"
            remote.first().doClick(0)
            follow.doClick(0)
            assertEquals(MergeTarget("main", false), panel.options().projectBase)
            choices.last().selectedItem = "自定义"
            controls.filterIsInstance<JTextField>().last().text = " develop "
            assertEquals(MergeTarget("develop", false), panel.options().projectBase)
            follow.doClick(0)
            assertNull(panel.options().projectBase)
            assertEquals(MergeTarget("main", false), panel.options().activeBase)
            panel.display(GitHintOptions(projectBase = MergeTarget("release/1.0")))
            assertFalse(follow.isSelected)
            assertEquals(MergeTarget("release/1.0"), panel.options().activeBase)
        }
    }

    @Test
    fun oldSwitchesArePreservedAndTheInitialBaseRemainsMaster() {
        assertEquals(GitHintOptions(), read())
        assertEquals(MergeTarget("master", true), read().activeBase)
        app["worktreelens.inlineBlame"] = "false"
        app["worktreelens.mergedBranches"] = "false"
        assertFalse(read().blame)
        assertNull(read().activeBase)
        app["gitprism.mergedBranches"] = "true"
        assertEquals(MergeTarget(), read().activeBase)
        app["gitprism.mergedBranches"] = "FALSE"
        app["worktreelens.mergedBranches"] = "true"
        assertNull(read().activeBase)
    }

    @Test
    fun evenAnIdenticalOverrideStaysIndependentUntilBothProjectKeysAreRemoved() {
        save(read().copy(projectBase = MergeTarget()))
        val defaults = MergeTarget("main", false)
        save(read().copy(defaultBase = defaults))
        assertEquals(MergeTarget(), read().activeBase)
        assertEquals(defaults, GitHintOptions.read(app::get) { null }.activeBase)
        val custom = MergeTarget("team/develop", true)
        save(read().copy(projectBase = custom, merged = false))
        assertNull(read().activeBase)
        save(read().copy(merged = true))
        assertEquals(custom, read().activeBase)
        save(read().copy(projectBase = null))
        assertTrue(project.isEmpty())
        assertEquals(defaults, read().activeBase)
        save(read().copy(defaultBase = MergeTarget("release")))
        assertEquals(MergeTarget("release"), read().activeBase)
    }

    @Test
    fun invalidInputDoesNotPartiallyApplyOtherChanges() {
        for (options in listOf(
            GitHintOptions(blame = false, defaultBase = MergeTarget(" ")),
            GitHintOptions(defaultBase = MergeTarget("main"), projectBase = MergeTarget("bad..name")),
        )) {
            assertFailsWith<ConfigurationException> { save(options) }
            assertTrue(app.isEmpty())
            assertTrue(project.isEmpty())
        }
    }

    @Test
    fun invalidStoredValuesDoNotBecomeGitArguments() {
        val defaults = MergeTarget("main", false)
        save(GitHintOptions(defaultBase = defaults, projectBase = MergeTarget("develop")))
        project["gitprism.mergeBase"] = "HEAD~1"
        assertEquals(defaults, read().activeBase)
        app["gitprism.mergeBase"] = "refs/remotes/origin/main"
        assertEquals(MergeTarget(), read().activeBase)
    }
}
