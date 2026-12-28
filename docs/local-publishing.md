# Git Prism · Local updates / 本地更新

[English](#local-signing-and-updates) · [简体中文](#本地签名和更新) · [Development / 开发](development.md)

## 本地签名和更新

在本机 IDEA 2026.3.1 上已验证使用 `file://` 本地仓库更新，无需启动服务器。

1. 将签名证书 `chain.crt` 和私钥 `private.pem` 放入 `~/.config/git-prism/signing/`。私钥只允许当前用户读取，使用加密私钥时设置环境变量 `GIT_PRISM_KEY_PASSWORD`。
2. 创建目录 `~/.config/git-prism/repository/` 启用本地发布。可用 `GIT_PRISM_SIGNING_DIR` 和 `GIT_PRISM_REPOSITORY_DIR` 分别覆盖这两个目录。
3. 提高 `build.gradle.kts` 中的版本号，运行 `./gradlew buildPlugin`。验签通过后，构建会先复制签名 ZIP，再原子替换 `updatePlugins.xml`。同一版本重新构建不会触发 IDEA 升级。
4. 首次配置时，在 **Settings → Plugins → ⚙ → Manage Plugin Repositories** 添加构建输出中 `Git Prism repository` 后的完整地址。若之前从磁盘安装，在 **Git Prism → Additional Info → Updates from** 选择这个地址。
5. IDEA 检测到新版本后，在插件页点击 **Update**。根据提示重启 IDE。

未启用本地仓库时仍可用 `./gradlew buildPlugin` 构建普通 ZIP。已配置签名时可用 `./gradlew verifyPluginSignature` 构建并验证签名包。运行 `./src/test/local-repository.sh` 可用临时仓库测试发布和跳过验签的行为，需要 Python 3 和签名配置。

**更新来源**应指向当前机器生成的 `file:///…/updatePlugins.xml`。GitHub Releases 提供手动安装包。若只从 GitHub 下载 ZIP，升级时再次从磁盘安装新版本即可。不要把本机索引、私钥或密码提交到仓库。

## Local signing and updates

Tested on IntelliJ IDEA 2026.3.1 with a local `file://` repository. No server is required.

1. Store `chain.crt` and `private.pem` in `~/.config/git-prism/signing/`. Restrict the private key to your user account. Set `GIT_PRISM_KEY_PASSWORD` for encrypted keys.
2. Create `~/.config/git-prism/repository/` to opt into local publishing. Override either directory with `GIT_PRISM_SIGNING_DIR` or `GIT_PRISM_REPOSITORY_DIR`.
3. Increment the version in `build.gradle.kts` and run `./gradlew buildPlugin`. After signature verification the build copies the signed ZIP and atomically replaces `updatePlugins.xml`. Rebuilding the same version will not trigger an update.
4. Once per IDE, add the URL printed after `Git Prism repository` in **Settings → Plugins → ⚙ → Manage Plugin Repositories**. For an existing installation from disk, select this URL under **Git Prism → Additional Info → Updates from**.
5. When IDEA detects a newer version, click **Update** on the plugin page and restart if prompted.

Without a configured repository, `./gradlew buildPlugin` still builds a regular ZIP. With signing configured, `./gradlew verifyPluginSignature` builds and verifies the signed ZIP. Run `./src/test/local-repository.sh` to test publication in a temporary directory, including the case where verification is skipped. This test requires Python 3 and signing credentials.

**Updates from** should point to the generated `file:///…/updatePlugins.xml` on this machine. If you use GitHub Releases, install each new ZIP from disk. Keep the local index, private key and password out of the repository.
