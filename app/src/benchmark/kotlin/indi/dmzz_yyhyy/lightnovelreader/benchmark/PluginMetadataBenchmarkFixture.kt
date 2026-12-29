package indi.dmzz_yyhyy.lightnovelreader.benchmark

import indi.dmzz_yyhyy.lightnovelreader.data.plugin.PluginMetadata
import io.nightfish.lightnovelreader.api.ApiMetadata
import io.nightfish.lightnovelreader.api.plugin.Plugin
import kotlinx.serialization.json.Json

internal fun verifyPluginHomePage() {
    fun parse(homePageUrl: String): PluginMetadata {
        val plugin = Plugin(
            name = "Test",
            namespace = "test.plugin",
            version = 1,
            versionName = "1.0",
            author = "Fixture",
            description = "",
            updateUrl = "https://example.org/plugin.toml",
            apiVersion = ApiMetadata.API_VERSION,
            homePageUrl = homePageUrl
        )
        return PluginMetadata.parse(plugin, plugin.namespace, hasSignature = false)
    }

    val empty = parse("")
    check(empty.homePageUrl == null)
    val withoutHomePage = Json.encodeToString(empty)
    check("homePageUrl" !in withoutHomePage)
    check(Json.decodeFromString<PluginMetadata>(withoutHomePage) == empty)
    check(parse(" \t ").homePageUrl == null)
    val homePage = "https://example.org/plugins/test?lang=en#about"
    val metadata = parse(homePage)
    check(metadata.homePageUrl == homePage)
    check(metadata.updateUrl == "https://example.org/plugin.toml")
    check(Json.decodeFromString<PluginMetadata>(Json.encodeToString(metadata)) == metadata)
}
