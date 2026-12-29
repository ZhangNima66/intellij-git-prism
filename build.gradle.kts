import org.jetbrains.intellij.platform.gradle.tasks.PatchPluginXmlTask
import org.jetbrains.intellij.platform.gradle.tasks.SignPluginTask
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

plugins {
    kotlin("jvm") version "2.5.0"
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "io.github.zhangnima66.gitprism"
version = "0.12.1"

val prismHome = file(System.getProperty("user.home")).resolve(".config/git-prism")
val localRepository = providers.environmentVariable("GIT_PRISM_REPOSITORY_DIR").orNull?.let { file(it) }
    ?: prismHome.resolve("repository").takeIf { it.isDirectory }

val signingDir = providers.environmentVariable("GIT_PRISM_SIGNING_DIR").orNull?.let { file(it) }
    ?: prismHome.resolve("signing").takeIf { localRepository != null || it.isDirectory }

val ideaHome = "/Applications/IntelliJ IDEA.app/Contents"

repositories {
    intellijPlatform {
        defaultRepositories()
    }
    mavenCentral()
}

dependencies {
    intellijPlatform {
        local(ideaHome)
        bundledPlugin("com.intellij.platform.vcs")
        bundledPlugin("Git4Idea")
    }
    testImplementation(kotlin("test-junit"))
    testImplementation("junit:junit:4.13.2")
}

kotlin {
    jvmToolchain(25)
}

intellijPlatform {
    // Pure Kotlin plugin with no Swing .form files or Java nullability instrumentation.
    instrumentCode = false
    signing {
        signingDir?.let { directory ->
            certificateChainFile = directory.resolve("chain.crt")
            privateKeyFile = directory.resolve("private.pem")
            password = providers.environmentVariable("GIT_PRISM_KEY_PASSWORD")
        }
    }
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "263.8311.190"
        }
    }
    pluginVerification {
        ides {
            local(ideaHome)
        }
    }
}

tasks.processResources {
    from("LICENSE") { into("META-INF") }
}

tasks.named("verifyPluginSignature") {
    dependsOn("signPlugin")
}

// 只有显式指定仓库或在本机创建了仓库目录，才在打包后发布。
localRepository?.toPath()?.let { repository ->
    val signer = tasks.named<SignPluginTask>("signPlugin")
    val archive = signer.flatMap { it.signedArchiveFile }
    val descriptor = tasks.named<PatchPluginXmlTask>("patchPluginXml").flatMap { it.outputFile }

    // 在验签任务内发布，跳过或未通过验签时不更新仓库。
    tasks.named("verifyPluginSignature") {
        dependsOn("buildPlugin")
        inputs.file(descriptor)
        doLast {
            check(signer.get().state.executed) { "签名任务未执行，无法发布到本地仓库" }
            val zip = archive.get().asFile.toPath()
            val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            val plugin = parser.parse(descriptor.get().asFile)
            val index = parser.newDocument()
            val entry = index.createElement("plugin")
            index.appendChild(index.createElement("plugins")).appendChild(entry)
            for (key in listOf("id", "version")) {
                entry.setAttribute(key, plugin.getElementsByTagName(key).item(0).textContent)
            }
            val target = repository.resolve(zip.fileName)
            entry.setAttribute("url", target.toUri().toASCIIString())
            for (key in listOf("name", "vendor", "description", "idea-version")) {
                entry.appendChild(index.importNode(plugin.getElementsByTagName(key).item(0), true))
            }

            // 先放好签名包，最后原子替换索引，避免 IDEA 读到半个文件。
            Files.createDirectories(repository)
            val temp = Files.createTempFile(repository, ".git-prism-", ".tmp")
            try {
                Files.copy(zip, temp, REPLACE_EXISTING)
                Files.move(temp, target, ATOMIC_MOVE, REPLACE_EXISTING)
                Files.newOutputStream(temp).use {
                    TransformerFactory.newInstance().newTransformer().transform(DOMSource(index), StreamResult(it))
                }
                val manifest = repository.resolve("updatePlugins.xml")
                Files.move(temp, manifest, ATOMIC_MOVE, REPLACE_EXISTING)
                logger.lifecycle("Git Prism repository: ${manifest.toUri()}")
            } finally {
                Files.deleteIfExists(temp)
            }
        }
    }

    tasks.named("buildPlugin") {
        finalizedBy("verifyPluginSignature")
    }
}
