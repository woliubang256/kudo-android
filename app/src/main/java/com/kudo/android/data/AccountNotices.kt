package com.kudo.android.data

import okhttp3.HttpUrl

enum class NoticeGroup(val title: String, private val types: Set<Int>) {
    ALL("全部", emptySet()), REPLIES("回复", setOf(1, 2, 3, 15)),
    LIKES("赞", setOf(5, 19, 25)), MESSAGES("私信", setOf(6, 7, 16));
    fun includes(notice: Notice) = this == ALL || notice.type in types
}
data class NoticePage(val notices: List<Notice>, val next: String?)

private const val FIRST_NOTICE_PAGE = "/notifications?limit=30"

suspend fun CommunityRepository.noticePage(next: String? = null): NoticePage {
    val request = next?.let { noticePageUrl(it) ?: throw ApiFailure(FailureKind.SERVER, "服务器返回了无效的通知分页地址") }
        ?: client.resolve(FIRST_NOTICE_PAGE)
    val json = client.get(request.toString())
    if (json.optJSONArray("notifications") == null) throw ApiFailure(FailureKind.SERVER, "服务器未返回通知列表")

    val total = (json.opt("total_rows_notifications") as? Number)?.toLong()
    val cursor = (json.opt("load_more_notifications") as? String)?.let(::noticePageUrl)?.takeUnless { candidate ->
        val legacyOffset = candidate.queryParameter("offset")?.toLongOrNull()
        candidate == request || candidate == client.resolve(FIRST_NOTICE_PAGE) ||
            (legacyOffset != null && total != null && legacyOffset >= total)
    }
    return NoticePage(DiscourseParser.notices(json), cursor?.toString())
}

private fun CommunityRepository.noticePageUrl(link: String): HttpUrl? {
    if (link.isBlank()) return null
    val url = try { client.resolve(link) } catch (_: IllegalArgumentException) { return null }
    return url.takeIf {
        it.encodedPath.removeSuffix(".json") == "/notifications" && "recent" !in it.queryParameterNames
    }?.newBuilder()?.fragment(null)?.build()
}
