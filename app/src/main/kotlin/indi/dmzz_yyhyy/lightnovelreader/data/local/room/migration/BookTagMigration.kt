package indi.dmzz_yyhyy.lightnovelreader.data.local.room.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import io.nightfish.lightnovelreader.api.identifier.Identifier
import kotlinx.serialization.json.Json

/** 将旧书籍标签转换为带命名空间的标签列表 */
object BookTagMigration : Migration(19, 20) {
    private val wenku8TagIds = mapOf(
        "校园" to "school_life",
        "青春" to "youth",
        "恋爱" to "romance",
        "治愈" to "healing",
        "群像" to "ensemble_cast",
        "竞技" to "competition",
        "音乐" to "music",
        "美食" to "food",
        "旅行" to "travel",
        "欢乐向" to "comedy",
        "经营" to "management",
        "职场" to "workplace",
        "斗智" to "battle_of_wits",
        "脑洞" to "unusual_ideas",
        "宅文化" to "otaku_culture",
        "穿越" to "transmigration",
        "奇幻" to "fantasy",
        "魔法" to "magic",
        "异能" to "superpowers",
        "战斗" to "action",
        "科幻" to "science_fiction",
        "机战" to "mecha",
        "战争" to "war",
        "冒险" to "adventure",
        "龙傲天" to "overpowered_protagonist",
        "悬疑" to "mystery",
        "犯罪" to "crime",
        "复仇" to "revenge",
        "黑暗" to "dark",
        "猎奇" to "bizarre",
        "惊悚" to "thriller",
        "间谍" to "espionage",
        "末日" to "apocalypse",
        "游戏" to "gaming",
        "大逃杀" to "battle_royale",
        "青梅竹马" to "childhood_friends",
        "妹妹" to "younger_sister",
        "女儿" to "daughter",
        "JK" to "high_school_girls",
        "JC" to "middle_school_girls",
        "大小姐" to "heiress",
        "性转" to "gender_swap",
        "伪娘" to "cross_dressing",
        "人外" to "nonhuman",
        "后宫" to "harem",
        "百合" to "yuri",
        "耽美" to "boys_love",
        "NTR" to "ntr",
        "女性视角" to "female_perspective",
    )

    override fun migrate(db: SupportSQLiteDatabase) {
        val lightNovel = Identifier.Tag("c", "light_novel")
        db.compileStatement("UPDATE book_information SET tags = ? WHERE id = ?").use { update ->
            db.query("SELECT id, tags FROM book_information").use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
                    val book = Identifier.parseAs<Identifier.Book>(id)
                    val isWenku8 = book.namespace == "lightnovelreader.Wenku8"
                    val tags =
                        cursor.getString(1).split(',').filter(String::isNotBlank).map { name ->
                            Identifier.Tag(
                                book.namespace,
                                if (isWenku8) wenku8TagIds[name] ?: name else name
                            )
                        }
                    val migrated = if (isWenku8) listOf(lightNovel) + tags else tags
                    update.bindString(1, Json.encodeToString(migrated))
                    update.bindString(2, id)
                    update.executeUpdateDelete()
                }
            }
        }
    }
}
