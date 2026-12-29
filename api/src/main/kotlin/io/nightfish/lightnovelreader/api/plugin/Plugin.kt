package io.nightfish.lightnovelreader.api.plugin

/**
 * 用于标注插件的元数据。
 *
 * @property namespace 插件注册项所属的命名空间
 * @property name 插件显示名称
 * @property version 插件版本号（整数）
 * @property versionName 插件版本名称（字符串）
 * @property author 插件作者
 * @property description 插件的功能或用途描述
 * @property apiVersion 插件编译和运行所依赖的宿主 API 版本
 * @property homePageUrl 插件的网页主页地址。可省略，空白表示未设置
 * @property updateUrl TOML 更新清单的 HTTPS 直链。留空时跳过检查
 *
 * 清单的 `id` 必须是 APK 包名。宿主比较 `release.version_code` 与 [version]，
 * 显示 `release.version_name`    和可选的 `release.changelog`。可用 `target_api` 声明目标 API。
 * `release.download.file` 指向单个 APK 或 LNRP 文件，支持 HTTPS 地址和相对清单的路径。
 * 如提供 `release.download.sha1`，宿主会在安装前校验文件摘要。
 * [示例文件](https://raw.githubusercontent.com/yukonisen/plugin-distributions/7f655269ea151ff1d373f067967f9911a7a8bcff/plugin.toml)
 *
 *
 * 插件安装与运行时会验证该字段：
 * - 同组，且 `apiVersion <= 宿主版本` 时兼容
 * - 不同组，或高于宿主版本时视为不兼容
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class Plugin(
    val name: String,
    val namespace: String,
    val version: Int,
    val versionName: String,
    val author: String,
    val description: String,
    val updateUrl: String,
    val apiVersion: Int,
    val homePageUrl: String = ""
)
