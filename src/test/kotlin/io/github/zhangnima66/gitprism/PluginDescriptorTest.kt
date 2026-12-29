package io.github.zhangnima66.gitprism

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.*
import org.w3c.dom.Element

class PluginDescriptorTest {
    private val plugin = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(File("src/main/resources/META-INF/plugin.xml")).documentElement
    private val id = "io.github.zhangnima66.gitprism"

    private fun elements(name: String): List<Element> {
        val nodes = plugin.getElementsByTagName(name)
        return List(nodes.length) { nodes.item(it) as Element }
    }

    @Test
    fun independentPluginIdentity() {
        assertEquals(id, elements("id").single().textContent)
        assertEquals("Git Prism", elements("name").single().textContent)
        assertEquals("ZhangNima66", elements("vendor").single().textContent)
        assertEquals("Git Prism", elements("notificationGroup").single().getAttribute("id"))
        for (action in elements("action")) {
            if (action.getAttribute("overrides") == "true") {
                assertEquals("main.toolbar.git.Branches", action.getAttribute("id"))
            } else {
                assertTrue(action.getAttribute("id").startsWith("GitPrism."))
            }
            Class.forName(action.getAttribute("class"), false, javaClass.classLoader)
        }
    }

    @Test
    fun onlyTheMainToolbarBranchWidgetIsOverridden() {
        val widget = elements("action").single { it.getAttribute("overrides") == "true" }
        assertEquals("main.toolbar.git.Branches", widget.getAttribute("id"))
        assertEquals("$id.branch.WindowBranchAction", widget.getAttribute("class"))
        assertEquals(0, widget.getElementsByTagName("add-to-group").length)
    }

    @Test
    fun worktreeActionsAreAvailableInTools() {
        val group = elements("group").single { it.getAttribute("id") == "GitPrism.Tools" }
        assertEquals("Git Prism", group.getAttribute("text"))
        assertEquals("ToolsMenu", (group.getElementsByTagName("add-to-group").item(0) as Element).getAttribute("group-id"))
        for (name in listOf("WorktreeDiagnostics", "ResyncWorktrees")) {
            val action = elements("action").single { it.getAttribute("id") == "GitPrism.$name" }
            assertEquals(group, action.parentNode)
            assertEquals("$id.diagnostics.${name}Action", action.getAttribute("class"))
        }
    }

    @Test
    fun worktreesUseTheProjectWindowAndAProjectLevelPreference() {
        for ((element, type) in mapOf("projectViewPane" to "WorktreePane", "treeStructureProvider" to "ClaudeFolderFilter")) {
            val implementation = elements(element).single().getAttribute("implementation")
            assertEquals("$id.browser.$type", implementation)
            Class.forName(implementation, false, javaClass.classLoader)
        }
        val page = elements("projectConfigurable").single { it.getAttribute("id") == "$id.worktrees" }
        assertEquals("true", page.getAttribute("nonDefaultProject"))
    }

    @Test
    fun toolsContainsOneGroupWithFeatureSettingsPages() {
        val pages = elements("applicationConfigurable") + elements("projectConfigurable")
        val root = pages.single { it.getAttribute("parentId") == "tools" }
        assertEquals(id, root.getAttribute("id"))
        assertEquals("Git Prism", root.getAttribute("displayName"))
        val children = pages.filter { it.getAttribute("parentId") == id }
        assertEquals(listOf("AI Commit", "Git 提示", "工作树"), children.map { it.getAttribute("displayName") })
        assertEquals(listOf("$id.commit", "$id.hints", "$id.worktrees"), children.map { it.getAttribute("id") })
        val hints = children.single { it.getAttribute("id") == "$id.hints" }
        assertEquals("projectConfigurable", hints.tagName)
        assertEquals("false", hints.getAttribute("nonDefaultProject"))
        Class.forName(hints.getAttribute("instance"), false, javaClass.classLoader)
            .getConstructor(com.intellij.openapi.project.Project::class.java)
        for (page in pages) Class.forName(page.getAttribute("instance"), false, javaClass.classLoader)
    }
}
