# Git Prism · Development / 开发

[English](../README.md) · [简体中文](../README.zh.md) · [Local publishing / 本地发布](local-publishing.md)

## Build environment / 构建环境

Git Prism targets IntelliJ IDEA 2026.3.1 (build `263.8311.190`) with the bundled Git plugin and JBR 25. The build uses a local macOS installation. If your installation differs, adjust both paths before running the Gradle wrapper.

项目使用本机 IntelliJ IDEA 2026.3.1、内置 Git 插件和 JBR 25。默认路径适用于 macOS，安装位置不同时请同时调整以下两处。

| File / 文件 | Setting / 配置 | Default / 默认值 |
| --- | --- | --- |
| [build.gradle.kts](../build.gradle.kts) | `ideaHome` | `/Applications/IntelliJ IDEA.app/Contents` |
| [gradle.properties](../gradle.properties) | `org.gradle.java.home` | `/Applications/IntelliJ IDEA.app/Contents/jbr/Contents/Home` |

## Test and package / 测试与打包

```bash
./gradlew test buildPlugin -x verifyPluginSignature --no-daemon
./gradlew runIde
```

The first command writes a ZIP under `build/distributions/`. Skipping signature verification here prevents an incidental update to a configured local repository. The second starts a sandbox IDE.

第一条命令在 `build/distributions/` 生成普通 ZIP。跳过验签可避免测试时覆盖已配置的本地更新仓库。第二条命令启动独立的 IDEA 沙箱。

## Compatibility / 兼容性

```bash
./gradlew verifyPlugin -x verifyPluginSignature --no-daemon
```

The branches popup and Git Log integrations depend on internal platform APIs. The default verifier fails on `INTERNAL_API_USAGES`. Inspect `build/reports/pluginVerifier/` and test these views in the sandbox before targeting another IDE build.

分支弹窗和 Git Log 界面使用了平台内部 API，默认校验会因 `INTERNAL_API_USAGES` 失败。升级目标 IDE 时，请查阅 `build/reports/pluginVerifier/` 的报告并在沙箱验证这些界面。

## Signed builds / 签名构建

With local publishing enabled, `buildPlugin` also signs, verifies and publishes the ZIP. Follow the [local update guide](local-publishing.md) for prerequisites and testing in a temporary repository.

启用本地发布后，`buildPlugin` 还会执行签名、验签和发布。准备证书及使用临时仓库验证的步骤见[本地签名和更新](local-publishing.md#本地签名和更新)。
