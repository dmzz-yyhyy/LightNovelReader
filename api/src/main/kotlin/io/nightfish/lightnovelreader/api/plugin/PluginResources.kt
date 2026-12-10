package io.nightfish.lightnovelreader.api.plugin

import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.util.TypedValue
import androidx.annotation.ArrayRes
import androidx.annotation.ColorInt
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.vectorResource
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.getOrElse
import org.xmlpull.v1.XmlPullParser

/**
 * 读取当前插件 APK 中的 Android 资源，由宿主通过构造函数注入。
 * 使用插件自己的 `R` 类，资源配置跟随宿主。找不到资源时会抛出 [Resources.NotFoundException]。
 * APK 加载失败时也会抛出该异常，可从 `cause` 获取原始错误。
 *
 * 在插件的构造函数中声明 `private val resources: PluginResources` 后，普通 Kotlin 代码可调用
 * `resources.getString(R.string.title)`，Compose 中可调用 `resources.stringResource(R.string.title)`。
 *
 * @since Api 4
 */
abstract class PluginResources {
    /**
     * 获取插件 APK 的资源表。
     *
     * @param configuration Compose 当前的 Android 配置，其他调用传 `null` 以跟随宿主应用配置。
     * @return 插件的资源表或加载错误。
     * @since Api 4
     */
    protected abstract fun resolveResources(configuration: Configuration?): Result<Resources, Throwable>

    /**
     * 读取字符串资源。
     *
     * @param id 插件的 `R.string` 资源 ID。
     * @return 当前配置下的字符串。
     * @since Api 4
     */
    fun getString(@StringRes id: Int): String = resources().getString(id)

    /**
     * 读取并格式化字符串资源。
     *
     * @param id 插件的 `R.string` 资源 ID。
     * @param formatArgs 按资源中占位符顺序传入的参数。
     * @return 格式化后的字符串。
     * @since Api 4
     */
    fun getString(@StringRes id: Int, vararg formatArgs: Any): String =
        resources().getString(id, *formatArgs)

    /**
     * 按数量选择复数字符串。
     *
     * @param id 插件的 `R.plurals` 资源 ID。
     * @param count 用于选择复数形式的数量。
     * @return 当前配置下对应形式的字符串。
     * @since Api 4
     */
    fun getQuantityString(@PluralsRes id: Int, count: Int): String =
        resources().getQuantityString(id, count)

    /**
     * 按数量选择复数字符串并格式化。
     *
     * @param id 插件的 `R.plurals` 资源 ID。
     * @param count 用于选择复数形式的数量。
     * @param formatArgs 按资源中占位符顺序传入的参数。资源含数量占位符时需传入数量。
     * @return 格式化后的复数字符串。
     * @since Api 4
     */
    fun getQuantityString(@PluralsRes id: Int, count: Int, vararg formatArgs: Any): String =
        resources().getQuantityString(id, count, *formatArgs)

    /**
     * 读取字符串数组。
     *
     * @param id 插件的 `R.array` 字符串数组资源 ID。
     * @return 当前配置下的字符串数组。
     * @since Api 4
     */
    fun getStringArray(@ArrayRes id: Int): Array<String> = resources().getStringArray(id)

    /**
     * 读取颜色资源。状态颜色列表返回默认颜色。
     *
     * @param id 插件的 `R.color` 资源 ID。
     * @return ARGB 颜色值。
     * @since Api 4
     */
    @ColorInt
    fun getColor(@ColorRes id: Int): Int = resources().getColor(id, null)

    /**
     * 读取 drawable 资源。
     *
     * @param id 插件的 `R.drawable` 资源 ID。
     * @return 由 Android 加载的 drawable。
     * @since Api 4
     */
    fun getDrawable(@DrawableRes id: Int): Drawable = resources().getDrawable(id, null)

    /**
     * 在 Compose 中读取字符串，并随 Android 配置变化更新。
     *
     * @param id 插件的 `R.string` 资源 ID。
     * @return 当前配置下的字符串。
     * @since Api 4
     */
    @Composable
    fun stringResource(@StringRes id: Int): String = resources(LocalConfiguration.current).getString(id)

    /**
     * 在 Compose 中读取并格式化字符串。
     *
     * @param id 插件的 `R.string` 资源 ID。
     * @param formatArgs 按资源中占位符顺序传入的参数。
     * @return 格式化后的字符串。
     * @since Api 4
     */
    @Composable
    fun stringResource(@StringRes id: Int, vararg formatArgs: Any): String =
        resources(LocalConfiguration.current).getString(id, *formatArgs)

    /**
     * 在 Compose 中按数量选择复数字符串。
     *
     * @param id 插件的 `R.plurals` 资源 ID。
     * @param count 用于选择复数形式的数量。
     * @return 当前配置下对应形式的字符串。
     * @since Api 4
     */
    @Composable
    fun pluralStringResource(@PluralsRes id: Int, count: Int): String =
        resources(LocalConfiguration.current).getQuantityString(id, count)

    /**
     * 在 Compose 中按数量选择复数字符串并格式化。
     *
     * @param id 插件的 `R.plurals` 资源 ID。
     * @param count 用于选择复数形式的数量。
     * @param formatArgs 按资源中占位符顺序传入的参数。资源含数量占位符时需传入数量。
     * @return 格式化后的复数字符串。
     * @since Api 4
     */
    @Composable
    fun pluralStringResource(@PluralsRes id: Int, count: Int, vararg formatArgs: Any): String =
        resources(LocalConfiguration.current).getQuantityString(id, count, *formatArgs)

    /**
     * 在 Compose 中读取字符串数组。
     *
     * @param id 插件的 `R.array` 字符串数组资源 ID。
     * @return 当前配置下的字符串数组。
     * @since Api 4
     */
    @Composable
    fun stringArrayResource(@ArrayRes id: Int): Array<String> =
        resources(LocalConfiguration.current).getStringArray(id)

    /**
     * 在 Compose 中读取颜色。状态颜色列表返回默认颜色。
     *
     * @param id 插件的 `R.color` 资源 ID。
     * @return 当前配置下的 Compose 颜色。
     * @since Api 4
     */
    @Composable
    fun colorResource(@ColorRes id: Int): Color = Color(resources(LocalConfiguration.current).getColor(id, null))

    /**
     * 在 Compose 中读取位图或矢量 drawable。其他 drawable 可用 [getDrawable] 读取。
     *
     * @param id 插件的 `R.drawable` 资源 ID。
     * @return 绘制资源的 Compose [Painter]。
     * @since Api 4
     */
    @Composable
    fun painterResource(@DrawableRes id: Int): Painter {
        val configuration = LocalConfiguration.current
        val resources = resources(configuration)
        val path = remember(resources, configuration, id) {
            TypedValue().also { resources.getValue(id, it, true) }.string
        }
        return if (path?.endsWith(".xml") == true) {
            val vector = remember(resources, configuration, id) { loadVector(resources, id) }
            rememberVectorPainter(vector)
        } else {
            remember(resources, configuration, id) { BitmapPainter(ImageBitmap.imageResource(resources, id)) }
        }
    }

    private fun resources(configuration: Configuration? = null): Resources =
        resolveResources(configuration).getOrElse { cause ->
            throw Resources.NotFoundException("Unable to load plugin resources").apply { initCause(cause) }
        }

    @Suppress("ResourceType")
    private fun loadVector(resources: Resources, @DrawableRes id: Int): ImageVector {
        resources.getXml(id).use { parser ->
            while (parser.eventType != XmlPullParser.START_TAG && parser.eventType != XmlPullParser.END_DOCUMENT) {
                parser.next()
            }
            if (parser.name != "vector") {
                throw Resources.NotFoundException("Drawable ${id.toString(16)} is not a vector")
            }
        }
        return ImageVector.vectorResource(res = resources, resId = id)
    }
}
