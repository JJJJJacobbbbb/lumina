package com.genui.learn.core.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSearchEngineTest {

    @Test
    fun autoClassifierTriggersOnTimeSensitiveAndExplicitQueriesOnly() {
        assertTrue(WebSearchClassifier.shouldSearch("今天北京天气怎么样", WebSearchMode.AUTO))
        assertTrue(WebSearchClassifier.shouldSearch("帮我查一下 DeepSeek 最新版本", WebSearchMode.AUTO))
        assertTrue(WebSearchClassifier.shouldSearch("看看 https://xiaohu.ai/article/openai-intelligent-ui/", WebSearchMode.AUTO))
        assertFalse(WebSearchClassifier.shouldSearch("推导一下傅里叶变换的性质", WebSearchMode.AUTO))
        assertFalse(WebSearchClassifier.shouldSearch("写一个 Kotlin 快速排序", WebSearchMode.AUTO))
        assertFalse(WebSearchClassifier.shouldSearch("今天天气怎么样", WebSearchMode.OFF))
        assertTrue(WebSearchClassifier.shouldSearch("推导傅里叶变换", WebSearchMode.ALWAYS))
    }

    @Test
    fun parsesBingRssAndDuckDuckGoHtmlCleanly() {
        val sampleRss = """
            <rss><channel>
              <item>
                <title>Lumina &amp; AI Learning</title>
                <link>https://www.example.org/lumina</link>
                <description><![CDATA[<b>Fast</b> native Android study app.]]></description>
              </item>
            </channel></rss>
        """.trimIndent()
        val rssRes = WebSearchClient.parseBingRssXml(sampleRss, 5)
        assertEquals(1, rssRes.size)
        assertEquals("Lumina & AI Learning", rssRes[0].title)
        assertEquals("example.org", rssRes[0].siteName)
        assertEquals("Fast native Android study app.", rssRes[0].snippet)

        val sampleDdg = """
            <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fdocs.example.com%2Fguide&amp;rut=1">Guide &quot;Title&quot;</a>
            <a class="result__snippet">Detailed <b>summary</b> here.</a>
        """.trimIndent()
        val ddgRes = WebSearchClient.parseDuckDuckGoHtml(sampleDdg, 5)
        assertEquals(1, ddgRes.size)
        assertEquals("https://docs.example.com/guide", ddgRes[0].url)
        assertEquals("Guide \"Title\"", ddgRes[0].title)
        assertEquals("Detailed summary here.", ddgRes[0].snippet)
    }

    @Test
    fun formatsPromptContextAndStripsFileBlocksFromQuery() {
        val raw = "[文件: demo.kt]\n```\nfun main() {}\n```\n\n查一下 Kotlin 2.1 最新特性"
        assertEquals("查一下 Kotlin 2.1 最新特性", WebSearchClassifier.extractSearchQuery(raw))

        val ctx = WebSearchClassifier.formatContextForPrompt(
            query = "Kotlin 2.1",
            results = listOf(WebSearchResult("Kotlin 2.1 Release", "https://kotlinlang.org/docs", "New features", "kotlinlang.org")),
            dateText = "2026-12-22",
        )
        assertTrue(ctx.contains("[1] Kotlin 2.1 Release (kotlinlang.org)"))
        assertTrue(ctx.contains("2026-12-22"))
    }
}
