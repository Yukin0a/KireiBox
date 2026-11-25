package com.yuki.yukihub.guide

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideFlowTest {
    private fun zh(value: String) = """{"zh-Hans":{"value":"$value","is_machine":true}}"""

    private fun choice(
        ja: String,
        zh: String? = null,
        alt: String? = null,
    ) = """{"step_type":"choice","text":"$ja","localized":${zh?.let(::zh) ?: "{}"},
        "alternatives":[${alt?.let { """{"text":"$it","localized":{}}""" } ?: ""}],"achievement":false,"save_key":null}"""

    private fun save(key: String) =
        """{"step_type":"save","text":null,"localized":{},"alternatives":[],"achievement":false,"save_key":"$key"}"""

    private fun heading(text: String) =
        """{"step_type":"heading","text":"$text","localized":{},"alternatives":[],"achievement":false,"save_key":null}"""

    private fun node(
        type: String,
        key: String?,
    ) = """{"node_type":"$type","key":${key?.let { "\"$it\"" } ?: "null"}}"""

    private fun segment(
        key: String,
        from: String,
        to: String,
        steps: List<String>,
        condition: String? = null,
    ) = """{"key":"$key","from_node":$from,"to_node":$to,"condition":${condition?.let { "\"$it\"" } ?: "null"},
        "condition_localized":${condition?.let { zh("任意一人通关后") } ?: "{}"},"requires_ending_keys":[],
        "steps":[${steps.joinToString(",")}]}"""

    private fun ending(
        key: String,
        name: String,
        type: String,
        chars: List<String>,
        after: Boolean = false,
    ) = """{"key":"$key","name":"$name","localized":${zh(name)},"ending_type":"$type","after":$after,
        "character_keys":[${chars.joinToString(",") { "\"$it\"" }}]}"""

    private val chart =
        JSONObject(
            """{"id":"7","work_id":"1","source":"seiya","source_url":"https://example.invalid/w","source_updated_on":"2024-01-01",
            "characters":[
              {"key":"c1","name":"アー","display_name":"アー","character_id":"11","localized":${zh("阿")}},
              {"key":"c2","name":"ビー","display_name":"ビー","character_id":"12","localized":{}},
              {"key":"c3","name":"シー","display_name":"シー","character_id":"13","localized":${zh("西")}}],
            "chart":{
              "entries":[{"key":"start","unlocked_by_ending_key":null},{"key":"restart","unlocked_by_ending_key":"e1"}],
              "endings":[
                ${ending("e1", "A END1", "heroine", listOf("c1"))},
                ${ending("e2", "A END2", "heroine", listOf("c1"))},
                ${ending("e3", "END", "after", listOf("c1"), after = true)},
                ${ending("e4", "普通END", "normal", emptyList())},
                ${ending("e5", "B END", "heroine", listOf("c2"))},
                ${ending("e6", "C BAD", "bad", listOf("c3"))}],
              "segments":[
                ${segment("g1", node("entry", "start"), node("ending", "e1"), listOf(
                choice("どっちでも", "都行", alt = "もう一方"), save("sv01"), choice("あ1", "甲1"), choice("あ2", "甲2"),
                save("sv02"), choice("あ3", "甲3"), choice("★えっち"), heading("■アールート"), choice("あH"), save("sv03"), choice("あH2"),
            ))},
                ${segment("g2", node("save", "sv01"), node("ending", "e5"), listOf(
                choice("び1", "乙1"), choice("び2", "乙2"), save("sv04"), choice("び3", "乙3"),
            ))},
                ${segment("g3", node("save", "sv04"), node("ending", "e4"), listOf(choice("ん1", "普1")))},
                ${segment("g4", node("save", "sv02"), node("ending", "e6"), listOf(choice("し1", "丙1")), condition = "※誰か1人クリア後")},
                ${segment("g5", node("entry", "restart"), node("ending", "e2"), listOf(choice("り1")))},
                ${segment("g6", node("ending", "e1"), node("ending", "e3"), listOf(heading("■アーAFTER"), choice("あと")))},
                ${segment("g7", node("save", "sv03"), node("collect", null), listOf(choice("べつH")))}
              ]}}""",
        )

    private val walkthrough = GuideModel.parse(chart)

    private fun route(key: String) = walkthrough.routes.first { it.key == key }

    @Test
    fun afterStoriesAreNotRoutesOfTheirOwn() {
        assertEquals(listOf("e1", "e2", "e4", "e5", "e6"), walkthrough.routes.map { it.key })
        assertEquals("start", route("e5").root)
        assertEquals("restart", route("e2").root)
    }

    @Test
    fun aPathFromASaveStartsWithTheWayToThatSave() {
        val kinds = route("e5").steps.map { it.kind to it.text.primary() }
        assertEquals(
            listOf(
                GuideModel.Kind.ANY to "都行",
                GuideModel.Kind.SAVE to "",
                GuideModel.Kind.PICK to "乙1",
                GuideModel.Kind.PICK to "乙2",
                GuideModel.Kind.SAVE to "",
                GuideModel.Kind.PICK to "乙3",
            ),
            kinds,
        )
    }

    @Test
    fun theRouteSettlesAtItsHeadingAfterTheLastFork() {
        val e1 = route("e1")
        assertEquals(GuideModel.Kind.ROUTE, e1.steps[e1.settled].kind)
    }

    @Test
    fun flowShowsOnlyTheChoicesThatDecideTheEnding() {
        val blocks = GuideFlow.build(walkthrough, route("e1"))
        assertEquals(
            listOf(
                GuideFlow.Type.START,
                GuideFlow.Type.SAVE,
                GuideFlow.Type.FORK,
                GuideFlow.Type.CARD,
                GuideFlow.Type.SAVE,
                GuideFlow.Type.FORK,
                GuideFlow.Type.CARD,
                GuideFlow.Type.END,
            ),
            blocks.map { it.type },
        )
        val firstFork = blocks[2]
        assertEquals(listOf("普通END"), firstFork.left.map { it.name.primary() })
        assertEquals(listOf("B END"), firstFork.right.map { it.name.primary() })
        val card = blocks[3].choices
        assertEquals(listOf("甲1", "甲2"), card.map { it.text.primary() })
        assertEquals(listOf(true, false), card.map { it.decisive })
        assertEquals(listOf("C BAD"), blocks[5].right.map { it.name.primary() })
        assertEquals(listOf("甲3"), blocks[6].choices.map { it.text.primary() })
        assertTrue(blocks.last().endings.single().mine)
    }

    @Test
    fun aConditionShowsWithoutItsMarker() {
        val blocks = GuideFlow.build(walkthrough, route("e6"))
        val condition = blocks.first { it.type == GuideFlow.Type.CONDITION }
        assertEquals("任意一人通关后", condition.label)
        assertTrue(blocks.last().endings.single().bad)
    }

    @Test
    fun aRestartRouteSaysWhatUnlocksItAndFallsBackToTheOriginal() {
        val blocks = GuideFlow.build(walkthrough, route("e2"))
        assertEquals("再开", blocks[0].label)
        assertEquals("先通关 A END1", blocks[1].label)
        val only = blocks[2].choices.single().text
        assertEquals("り1", only.primary())
        assertNull(only.secondary())
    }

    @Test
    fun theOriginalSitsUnderTheChinese() {
        val text = route("e5").steps.first { it.kind == GuideModel.Kind.PICK }.text
        assertEquals("乙1", text.primary())
        assertEquals("び1", text.secondary())
    }

    @Test
    fun charactersKeepTheirOriginalNameWhenThereIsNoChinese() {
        assertEquals(listOf("阿", "ビー", "西"), walkthrough.characters.map { it.name.primary() })
        assertEquals(listOf("e5"), walkthrough.routesOf("c2").map { it.key })
        assertEquals(listOf("e4"), walkthrough.unattachedRoutes().map { it.key })
    }

    @Test
    fun forkNamesStayShort() {
        val blocks = GuideFlow.build(walkthrough, route("e4"))
        val forks = blocks.filter { it.type == GuideFlow.Type.FORK }
        assertTrue(forks.isNotEmpty())
        val all = GuideFlow.build(walkthrough, route("e1")).filter { it.type == GuideFlow.Type.FORK }.flatMap { it.left + it.right }
        assertEquals("普通END\nB END\nC BAD", GuideFlow.names(all))
        assertEquals("普通END\nB END\n等 4 个", GuideFlow.names(all + all.take(1)))
        assertEquals("1", GuideFlow.saveNumber("sv01"))
        assertEquals("12", GuideFlow.saveNumber("sv12"))
    }
}
