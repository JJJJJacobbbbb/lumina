package com.genui.learn.core.llm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.LocalDate
import java.util.concurrent.TimeUnit

enum class WebSearchMode(val wireValue: String, val label: String, val hint: String) {
    AUTO("AUTO", "智能自动", "涉及最新资讯、价格或实时事实时自动联网"),
    ALWAYS("ALWAYS", "始终联网", "每次提问前都会自动检索实时网页作为参考"),
    OFF("OFF", "关闭", "仅使用模型自身知识回答，不发起联网请求");

    companion object {
        fun fromWire(value: String?): WebSearchMode =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: AUTO
    }
}

enum class WebSearchProvider(
    val wireValue: String,
    val shortLabel: String,
    val subtitle: String,
    val needsApiKey: Boolean,
    val needsBaseUrl: Boolean,
    val keyPlaceholder: String = "粘贴 API Key",
) {
    AUTO_FREE("AUTO_FREE", "免密钥", "内置零配置开箱即用，自动回退 Bing / DuckDuckGo", false, false),
    BOCHA("BOCHA", "博查", "中文网页检索质量高（bochaai.com）", true, false, "sk-..."),
    TAVILY("TAVILY", "Tavily", "面向 AI 摘要优化的综合检索（tavily.com）", true, false, "tvly-..."),
    SERPER("SERPER", "Serper", "高速 Google 实时搜索接口（serper.dev）", true, false, "粘贴 Serper API Key"),
    BRAVE("BRAVE", "Brave", "独立索引、隐私优先的搜索接口（brave.com）", true, false, "BSA..."),
    SEARXNG("SEARXNG", "SearXNG", "自建聚合搜索实例（需开启 JSON 输出）", false, true, "https://your-searxng.example.com");

    companion object {
        fun fromWire(value: String?): WebSearchProvider =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: AUTO_FREE
    }
}

@Serializable
data class WebSearchResult(
    val title: String,
    val url: String,
    val snippet: String,
    val siteName: String = "",
)

data class WebSearchConfig(
    val mode: WebSearchMode = WebSearchMode.AUTO,
    val provider: WebSearchProvider = WebSearchProvider.AUTO_FREE,
    val apiKey: String = "",
    val customBaseUrl: String = "",
    val maxResults: Int = 5,
)

object WebSearchClassifier {
    private val urlRegex = Regex("""https?://\S+|\b[a-zA-Z0-9-]+\.(com|cn|org|net|ai|io|dev|edu|gov)\b""", RegexOption.IGNORE_CASE)
    private val explicitSearchKeywords = listOf(
        "搜索", "搜一下", "查一下", "查一查", "帮我查", "联网", "上网查", "网页", "官网", "原文", "链接",
        "search", "look up", "lookup", "google", "bing", "find online",
    )
    private val timeSensitiveKeywords = listOf(
        "最新", "今天", "今日", "昨天", "近期", "最近", "今年", "目前", "现在", "刚刚", "实时",
        "新闻", "动态", "快讯", "发布会", "股价", "市值", "汇率", "天气", "比分", "赛程", "冠军",
        "价格", "多少钱", "售价", "评测", "排行", "榜单", "版本", "更新日志", "发布了", "怎么样了",
        "2025", "2026", "2027",
        "latest", "recent", "current", "today", "news", "price", "weather", "release", "changelog", "score",
    )

    fun shouldSearch(rawQuery: String, mode: WebSearchMode): Boolean {
        val q = rawQuery.trim()
        if (q.length < 2) return false
        return when (mode) {
            WebSearchMode.OFF -> false
            WebSearchMode.ALWAYS -> true
            WebSearchMode.AUTO -> {
                if (urlRegex.containsMatchIn(q)) return true
                val lower = q.lowercase()
                explicitSearchKeywords.any { lower.contains(it) } ||
                    timeSensitiveKeywords.any { lower.contains(it) }
            }
        }
    }

    fun extractSearchQuery(rawUserMessage: String): String {
        // Strip prepended file attachment blocks like "[文件: foo.kt]\n```...```\n\n"
        val stripped = rawUserMessage
            .replace(Regex("""\[文件:[^\]]+]\s*`{3,}[\s\S]*?`{3,}\s*"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        return stripped.take(180)
    }

    fun formatContextForPrompt(
        query: String,
        results: List<WebSearchResult>,
        dateText: String = LocalDate.now().toString(),
    ): String {
        if (results.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("[联网检索参考 · ").append(dateText).append(" · 关键词: ").append(query).append("]\n")
        results.forEachIndexed { idx, r ->
            val site = r.siteName.ifBlank { extractHost(r.url) }
            sb.append("[").append(idx + 1).append("] ").append(r.title)
            if (site.isNotBlank()) sb.append(" (").append(site).append(")")
            sb.append("\n")
            if (r.snippet.isNotBlank()) sb.append(r.snippet.take(260)).append("\n")
            sb.append("URL: ").append(r.url).append("\n")
        }
        sb.append("请优先结合以上最新检索结果作答；涉及具体事实时可在句末用 [1]、[2] 标注对应来源编号。若检索结果与问题无关则忽略。\n\n")
        return sb.toString()
    }

    fun extractHost(url: String): String = try {
        URI(url).host?.removePrefix("www.").orEmpty()
    } catch (_: Exception) {
        ""
    }
}

object WebSearchClient {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private const val BROWSER_UA =
        "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    suspend fun search(query: String, config: WebSearchConfig): Result<List<WebSearchResult>> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) return@withContext Result.success(emptyList())
        val limit = config.maxResults.coerceIn(1, 8)
        runCatching {
            when (config.provider) {
                WebSearchProvider.AUTO_FREE -> searchAutoFree(cleanQuery, limit)
                WebSearchProvider.BOCHA -> searchBocha(cleanQuery, config.apiKey.trim(), limit)
                WebSearchProvider.TAVILY -> searchTavily(cleanQuery, config.apiKey.trim(), limit)
                WebSearchProvider.SERPER -> searchSerper(cleanQuery, config.apiKey.trim(), limit)
                WebSearchProvider.BRAVE -> searchBrave(cleanQuery, config.apiKey.trim(), limit)
                WebSearchProvider.SEARXNG -> searchSearxng(cleanQuery, config.customBaseUrl.trim(), limit)
            }
        }
    }

    private fun searchAutoFree(query: String, limit: Int): List<WebSearchResult> {
        val bing = runCatching { searchBingRss(query, limit) }.getOrDefault(emptyList())
        if (bing.isNotEmpty()) return bing
        val ddg = runCatching { searchDuckDuckGoHtml(query, limit) }.getOrDefault(emptyList())
        if (ddg.isNotEmpty()) return ddg
        throw IllegalStateException("免密钥检索暂不可用，请检查网络或在设置中配置搜索接口")
    }

    private fun searchBingRss(query: String, limit: Int): List<WebSearchResult> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder()
            .url("https://www.bing.com/search?format=rss&q=$encoded")
            .header("User-Agent", BROWSER_UA)
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Bing RSS HTTP ${resp.code}")
            val xml = resp.body?.string().orEmpty()
            return parseBingRssXml(xml, limit)
        }
    }

    internal fun parseBingRssXml(xml: String, limit: Int): List<WebSearchResult> {
        val itemRegex = Regex("""<item>([\s\S]*?)</item>""", RegexOption.IGNORE_CASE)
        val titleRegex = Regex("""<title>([\s\S]*?)</title>""", RegexOption.IGNORE_CASE)
        val linkRegex = Regex("""<link>([\s\S]*?)</link>""", RegexOption.IGNORE_CASE)
        val descRegex = Regex("""<description>([\s\S]*?)</description>""", RegexOption.IGNORE_CASE)
        val out = mutableListOf<WebSearchResult>()
        for (m in itemRegex.findAll(xml)) {
            if (out.size >= limit) break
            val block = m.groupValues[1]
            val title = cleanHtmlText(titleRegex.find(block)?.groupValues?.getOrNull(1).orEmpty())
            val url = cleanHtmlText(linkRegex.find(block)?.groupValues?.getOrNull(1).orEmpty())
            val snippet = cleanHtmlText(descRegex.find(block)?.groupValues?.getOrNull(1).orEmpty())
            if (title.isNotBlank() && url.startsWith("http")) {
                out.add(WebSearchResult(title, url, snippet, WebSearchClassifier.extractHost(url)))
            }
        }
        return out
    }

    private fun searchDuckDuckGoHtml(query: String, limit: Int): List<WebSearchResult> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder()
            .url("https://html.duckduckgo.com/html/?q=$encoded")
            .header("User-Agent", BROWSER_UA)
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("DuckDuckGo HTTP ${resp.code}")
            val html = resp.body?.string().orEmpty()
            return parseDuckDuckGoHtml(html, limit)
        }
    }

    internal fun parseDuckDuckGoHtml(html: String, limit: Int): List<WebSearchResult> {
        val linkRegex = Regex("""<a[^>]*class="[^"]*result__a[^"]*"[^>]*href="([^"]+)"[^>]*>([\s\S]*?)</a>""", RegexOption.IGNORE_CASE)
        val snippetRegex = Regex("""<a[^>]*class="[^"]*result__snippet[^"]*"[^>]*>([\s\S]*?)</a>|<div[^>]*class="[^"]*result__snippet[^"]*"[^>]*>([\s\S]*?)</div>""", RegexOption.IGNORE_CASE)
        val links = linkRegex.findAll(html).toList()
        val snippets = snippetRegex.findAll(html).map { m ->
            cleanHtmlText(m.groupValues[1].ifBlank { m.groupValues[2] })
        }.toList()
        val out = mutableListOf<WebSearchResult>()
        for (i in links.indices) {
            if (out.size >= limit) break
            val rawHref = cleanHtmlText(links[i].groupValues[1])
            val url = unwrapDdgUrl(rawHref)
            val title = cleanHtmlText(links[i].groupValues[2])
            val snippet = snippets.getOrElse(i) { "" }
            if (title.isNotBlank() && url.startsWith("http")) {
                out.add(WebSearchResult(title, url, snippet, WebSearchClassifier.extractHost(url)))
            }
        }
        return out
    }

    private fun unwrapDdgUrl(href: String): String {
        val idx = href.indexOf("uddg=")
        if (idx < 0) return if (href.startsWith("//")) "https:$href" else href
        val tail = href.substring(idx + 5).substringBefore('&')
        return runCatching { URLDecoder.decode(tail, "UTF-8") }.getOrDefault(href)
    }

    private fun searchBocha(query: String, apiKey: String, limit: Int): List<WebSearchResult> {
        require(apiKey.isNotBlank()) { "请先在设置中填写博查 API Key" }
        val payload = """{"query":${jsonEscape(query)},"summary":true,"count":$limit}"""
        val req = Request.Builder()
            .url("https://api.bochaai.com/v1/web-search")
            .header("Authorization", "Bearer $apiKey")
            .post(payload.toRequestBody(jsonMediaType))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("博查接口错误 (${resp.code})")
            val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val arr = root["data"]?.jsonObject?.get("webPages")?.jsonObject?.get("value")?.jsonArray ?: return emptyList()
            return arr.take(limit).mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                val title = o["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val url = o["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val snippet = o["summary"]?.jsonPrimitive?.contentOrNull
                    ?: o["snippet"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val site = o["siteName"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: WebSearchClassifier.extractHost(url)
                if (title.isNotBlank() && url.startsWith("http")) WebSearchResult(title, url, snippet, site) else null
            }
        }
    }

    private fun searchTavily(query: String, apiKey: String, limit: Int): List<WebSearchResult> {
        require(apiKey.isNotBlank()) { "请先在设置中填写 Tavily API Key" }
        val payload = """{"api_key":${jsonEscape(apiKey)},"query":${jsonEscape(query)},"max_results":$limit,"search_depth":"basic"}"""
        val req = Request.Builder()
            .url("https://api.tavily.com/search")
            .post(payload.toRequestBody(jsonMediaType))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Tavily 接口错误 (${resp.code})")
            val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val arr = root["results"]?.jsonArray ?: return emptyList()
            return arr.take(limit).mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                val title = o["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val url = o["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val snippet = o["content"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (title.isNotBlank() && url.startsWith("http")) {
                    WebSearchResult(title, url, snippet, WebSearchClassifier.extractHost(url))
                } else null
            }
        }
    }

    private fun searchSerper(query: String, apiKey: String, limit: Int): List<WebSearchResult> {
        require(apiKey.isNotBlank()) { "请先在设置中填写 Serper API Key" }
        val payload = """{"q":${jsonEscape(query)},"num":$limit}"""
        val req = Request.Builder()
            .url("https://google.serper.dev/search")
            .header("X-API-KEY", apiKey)
            .post(payload.toRequestBody(jsonMediaType))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Serper 接口错误 (${resp.code})")
            val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val arr = root["organic"]?.jsonArray ?: return emptyList()
            return arr.take(limit).mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                val title = o["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val url = o["link"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val snippet = o["snippet"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (title.isNotBlank() && url.startsWith("http")) {
                    WebSearchResult(title, url, snippet, WebSearchClassifier.extractHost(url))
                } else null
            }
        }
    }

    private fun searchBrave(query: String, apiKey: String, limit: Int): List<WebSearchResult> {
        require(apiKey.isNotBlank()) { "请先在设置中填写 Brave API Key" }
        val encoded = URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder()
            .url("https://api.search.brave.com/res/v1/web/search?q=$encoded&count=$limit")
            .header("X-Subscription-Token", apiKey)
            .header("Accept", "application/json")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Brave 接口错误 (${resp.code})")
            val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val arr = root["web"]?.jsonObject?.get("results")?.jsonArray ?: return emptyList()
            return arr.take(limit).mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                val title = o["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val url = o["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val snippet = o["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (title.isNotBlank() && url.startsWith("http")) {
                    WebSearchResult(title, url, snippet, WebSearchClassifier.extractHost(url))
                } else null
            }
        }
    }

    private fun searchSearxng(query: String, baseUrl: String, limit: Int): List<WebSearchResult> {
        val cleanBase = baseUrl.trimEnd('/')
        require(cleanBase.startsWith("http://") || cleanBase.startsWith("https://")) { "请填写完整的 SearXNG 实例地址（以 https:// 开头）" }
        val encoded = URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder()
            .url("$cleanBase/search?q=$encoded&format=json")
            .header("User-Agent", BROWSER_UA)
            .header("Accept", "application/json")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("SearXNG 接口错误 (${resp.code})")
            val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val arr = root["results"]?.jsonArray ?: return emptyList()
            return arr.take(limit).mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                val title = o["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val url = o["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val snippet = o["content"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (title.isNotBlank() && url.startsWith("http")) {
                    WebSearchResult(title, url, snippet, WebSearchClassifier.extractHost(url))
                } else null
            }
        }
    }

    private fun jsonEscape(value: String): String = buildString(value.length + 2) {
        append('"')
        for (c in value) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(c)
            }
        }
        append('"')
    }

    private fun cleanHtmlText(raw: String): String = raw
        .replace(Regex("""<!\[CDATA\[([\s\S]*?)]]>"""), "$1")
        .replace(Regex("""<[^>]+>"""), " ")
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&nbsp;", " ")
        .replace(Regex("""&#(\d+);""")) { m ->
            m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: ""
        }
        .replace(Regex("""\s+"""), " ")
        .trim()
}
