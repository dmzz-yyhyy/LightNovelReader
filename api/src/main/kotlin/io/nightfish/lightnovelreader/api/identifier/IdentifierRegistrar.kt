package io.nightfish.lightnovelreader.api.identifier

/**
 * 自定义标识符解析工厂的注册接口
 * 宿主注入绑定当前插件或数据源作用域的实例，卸载时自动撤销注册
 *
 * @since Api 4
 */
interface IdentifierRegistrar {
    /**
     * 注册自定义标识符的解析工厂
     * 已存在的类型不允许重复注册，工厂必须保留传入的命名空间与 id
     *
     * @param type 自定义类型字符串
     * @param factory 接收命名空间与 id 并创建自定义标识符的函数
     *
     * @since Api 4
     */
    fun register(type: String, factory: (String, String) -> Identifier.Custom)
}
