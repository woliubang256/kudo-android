package com.kudo.android.ui.topic

import com.kudo.android.ui.LinuxDoLink
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.nodes.Element

data class ArticleVideoSource(val url: String, val mimeType: String? = null)

internal fun hasArticleVideo(blocks: List<ArticleBlock>): Boolean = blocks.any { block -> when (block) {
    is ArticleBlock.Video -> true
    is ArticleBlock.Quote -> hasArticleVideo(block.blocks)
    is ArticleBlock.Callout -> hasArticleVideo(block.blocks)
    is ArticleBlock.Details -> hasArticleVideo(block.blocks)
    is ArticleBlock.Spoiler -> hasArticleVideo(block.blocks)
    is ArticleBlock.ListBlock -> block.items.any { hasArticleVideo(it.blocks) }
    else -> false
} }

internal fun parseArticleVideo(element: Element): ArticleBlock.Video? {
    fun url(raw: String): String? = LinuxDoLink.webUrl(raw)?.toHttpUrlOrNull()
        ?.takeIf { it.isHttps }?.toString()
    val sources = buildList {
        url(element.attr("src"))?.let { add(ArticleVideoSource(it)) }
        element.children().filter { it.normalName() == "source" }.forEach { source ->
            val type = source.attr("type").substringBefore(';').trim().lowercase()
            if (type.isNotEmpty() && !type.startsWith("video/") && type !in setOf(
                    "application/x-mpegurl", "application/vnd.apple.mpegurl", "application/dash+xml")) return@forEach
            url(source.attr("src"))?.let { add(ArticleVideoSource(it, type.ifEmpty { null })) }
        }
    }.distinctBy { it.url }
    if (sources.isEmpty()) return null
    val width = element.attr("width").toFloatOrNull()
    val height = element.attr("height").toFloatOrNull()
    val ratio = if (width != null && height != null && width.isFinite() && height.isFinite() && width > 0 && height > 0)
        (width / height).takeIf { it.isFinite() && it > 0 } else null
    return ArticleBlock.Video(sources, url(element.attr("poster")), ratio)
}
