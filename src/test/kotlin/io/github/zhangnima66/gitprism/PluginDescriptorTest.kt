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
            assertTrue(action.getAttribute("id").startsWith("GitPrism."))
            Class.forName(action.getAttribute("class"), false, javaClass.classLoader)
        }
    }

    @Test
    fun toolsContainsOneGroupWithTwoSettingsPages() {
        val pages = elements("applicationConfigurable")
        val root = pages.single { it.getAttribute("parentId") == "tools" }
        assertEquals(id, root.getAttribute("id"))
        assertEquals("Git Prism", root.getAttribute("displayName"))
        val children = pages.filter { it.getAttribute("parentId") == id }
        assertEquals(listOf("AI Commit", "Git 提示"), children.map { it.getAttribute("displayName") })
        assertEquals(listOf("$id.commit", "$id.hints"), children.map { it.getAttribute("id") })
        for (page in pages) Class.forName(page.getAttribute("instance"), false, javaClass.classLoader)
    }
}
