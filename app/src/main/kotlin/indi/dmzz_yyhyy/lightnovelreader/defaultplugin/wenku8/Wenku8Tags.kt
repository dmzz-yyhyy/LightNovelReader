package indi.dmzz_yyhyy.lightnovelreader.defaultplugin.wenku8

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import indi.dmzz_yyhyy.lightnovelreader.R
import io.nightfish.lightnovelreader.api.identifier.Identifier
import io.nightfish.lightnovelreader.api.tag.CommonTags
import io.nightfish.lightnovelreader.api.tag.TagRegistrar

internal object Wenku8Tags {
    private data class Definition(
        val id: String,
        val sourceName: String,
        @StringRes val nameRes: Int
    )

    val source = Identifier.DataSource(Identifier.HOST_NAMESPACE, "Wenku8")

    private val definitions = listOf(
        Definition("school_life", "校园", R.string.wenku8_tag_school_life),
        Definition("youth", "青春", R.string.wenku8_tag_youth),
        Definition("romance", "恋爱", R.string.wenku8_tag_romance),
        Definition("healing", "治愈", R.string.wenku8_tag_healing),
        Definition("ensemble_cast", "群像", R.string.wenku8_tag_ensemble_cast),
        Definition("competition", "竞技", R.string.wenku8_tag_competition),
        Definition("music", "音乐", R.string.wenku8_tag_music),
        Definition("food", "美食", R.string.wenku8_tag_food),
        Definition("travel", "旅行", R.string.wenku8_tag_travel),
        Definition("comedy", "欢乐向", R.string.wenku8_tag_comedy),
        Definition("management", "经营", R.string.wenku8_tag_management),
        Definition("workplace", "职场", R.string.wenku8_tag_workplace),
        Definition("battle_of_wits", "斗智", R.string.wenku8_tag_battle_of_wits),
        Definition("unusual_ideas", "脑洞", R.string.wenku8_tag_unusual_ideas),
        Definition("otaku_culture", "宅文化", R.string.wenku8_tag_otaku_culture),
        Definition("transmigration", "穿越", R.string.wenku8_tag_transmigration),
        Definition("fantasy", "奇幻", R.string.wenku8_tag_fantasy),
        Definition("magic", "魔法", R.string.wenku8_tag_magic),
        Definition("superpowers", "异能", R.string.wenku8_tag_superpowers),
        Definition("action", "战斗", R.string.wenku8_tag_action),
        Definition("science_fiction", "科幻", R.string.wenku8_tag_science_fiction),
        Definition("mecha", "机战", R.string.wenku8_tag_mecha),
        Definition("war", "战争", R.string.wenku8_tag_war),
        Definition("adventure", "冒险", R.string.wenku8_tag_adventure),
        Definition(
            "overpowered_protagonist",
            "龙傲天",
            R.string.wenku8_tag_overpowered_protagonist
        ),
        Definition("mystery", "悬疑", R.string.wenku8_tag_mystery),
        Definition("crime", "犯罪", R.string.wenku8_tag_crime),
        Definition("revenge", "复仇", R.string.wenku8_tag_revenge),
        Definition("dark", "黑暗", R.string.wenku8_tag_dark),
        Definition("bizarre", "猎奇", R.string.wenku8_tag_bizarre),
        Definition("thriller", "惊悚", R.string.wenku8_tag_thriller),
        Definition("espionage", "间谍", R.string.wenku8_tag_espionage),
        Definition("apocalypse", "末日", R.string.wenku8_tag_apocalypse),
        Definition("gaming", "游戏", R.string.wenku8_tag_gaming),
        Definition("battle_royale", "大逃杀", R.string.wenku8_tag_battle_royale),
        Definition("childhood_friends", "青梅竹马", R.string.wenku8_tag_childhood_friends),
        Definition("younger_sister", "妹妹", R.string.wenku8_tag_younger_sister),
        Definition("daughter", "女儿", R.string.wenku8_tag_daughter),
        Definition("high_school_girls", "JK", R.string.wenku8_tag_high_school_girls),
        Definition("middle_school_girls", "JC", R.string.wenku8_tag_middle_school_girls),
        Definition("heiress", "大小姐", R.string.wenku8_tag_heiress),
        Definition("gender_swap", "性转", R.string.wenku8_tag_gender_swap),
        Definition("cross_dressing", "伪娘", R.string.wenku8_tag_cross_dressing),
        Definition("nonhuman", "人外", R.string.wenku8_tag_nonhuman),
        Definition("harem", "后宫", R.string.wenku8_tag_harem),
        Definition("yuri", "百合", R.string.wenku8_tag_yuri),
        Definition("boys_love", "耽美", R.string.wenku8_tag_boys_love),
        Definition("ntr", "NTR", R.string.wenku8_tag_ntr),
        Definition("female_perspective", "女性视角", R.string.wenku8_tag_female_perspective),
    )
    private val bySourceName = definitions.associateBy { it.sourceName }
    private val byId = definitions.associateBy { it.id }

    /** 网站返回及查询使用的标签名称 */
    val names: Set<String> = bySourceName.keys

    fun identifier(name: String): Identifier.Tag =
        source.child(Identifier::Tag, bySourceName[name]?.id ?: name)

    fun sourceName(tag: Identifier.Tag): String? =
        if (tag.namespace == source.sourceNamespace) byId[tag.id]?.sourceName else null

    fun fromNames(names: List<String>): List<Identifier.Tag> =
        listOf(CommonTags.lightNovel) + names.filter(String::isNotBlank).map(::identifier)

    fun register(registrar: TagRegistrar) {
        definitions.forEach { registrar.registerTag(source.child(Identifier::Tag, it.id)) }
        registrar.registerNameResolver { tag ->
            if (tag.namespace != source.sourceNamespace) return@registerNameResolver null
            val definition = byId[tag.id] ?: return@registerNameResolver null
            val name: @Composable () -> String = { stringResource(definition.nameRes) }
            name
        }
    }
}
