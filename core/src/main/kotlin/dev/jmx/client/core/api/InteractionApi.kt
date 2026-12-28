package dev.jmx.client.core.api

import dev.jmx.client.core.network.JmxApiClient
import dev.jmx.client.core.network.apiRequest
import dev.jmx.client.core.protocol.ApiRoute
import dev.jmx.client.core.result.JmxError
import dev.jmx.client.core.result.JmxResult

class InteractionApi(
    private val apiClient: JmxApiClient
) {
    suspend fun likeAlbum(albumId: String): JmxResult<ActionResult> {
        if (albumId.isBlank()) return JmxResult.Failure(JmxError.Schema("albumId 为空", field = "albumId"))
        return action(
            ApiRoute.Like,
            form = {
                form("id", albumId)
            }
        )
    }

    suspend fun favoriteAlbum(albumId: String): JmxResult<ActionResult> {
        if (albumId.isBlank()) return JmxResult.Failure(JmxError.Schema("albumId 为空", field = "albumId"))
        return when (val result = action(
            ApiRoute.FavoriteAction,
            form = { form("aid", albumId) },
        )) {
            is JmxResult.Failure -> result
            is JmxResult.Success -> result.value.requireFavoriteSuccess()
        }
    }

    /** 移动已有收藏；favorite 是 toggle，不能用作资料夹搬移。 */
    suspend fun moveFavoritesToFolder(albumIds: List<String>, folderId: Int): JmxResult<ActionResult> {
        if (folderId <= 0) return JmxResult.Failure(JmxError.Schema("请选择实际收藏资料夹", field = "folder_id"))
        if (albumIds.isEmpty() || albumIds.any { !it.matches(Regex("[0-9]+")) }) {
            return JmxResult.Failure(JmxError.Schema("漫画编号无效", field = "aid"))
        }
        return when (val result = action(ApiRoute.FavoriteFolderAction) {
            form("type", "move")
            form("folder_id", folderId.toString())
            form("aid", albumIds.distinct().joinToString(","))
        }) {
            is JmxResult.Failure -> result
            is JmxResult.Success -> result.value.requireFavoriteSuccess()
        }
    }

    /** 新增收藏资料夹；复用 /favorite_folder 签名与表单编码，并校验业务 status。 */
    suspend fun createFavoriteFolder(folderName: String): JmxResult<ActionResult> {
        val trimmed = folderName.trim()
        if (trimmed.isEmpty()) {
            return JmxResult.Failure(JmxError.Schema("请输入资料夹名称", field = "folder_name"))
        }
        return when (val result = action(ApiRoute.FavoriteFolderAction) {
            form("type", "add")
            form("folder_name", trimmed)
        }) {
            is JmxResult.Failure -> result
            is JmxResult.Success -> result.value.requireFavoriteSuccess()
        }
    }

    suspend fun albumComments(
        albumId: String,
        page: Int = 1,
        mode: String = "manhua"
    ): JmxResult<CommentPage> {
        if (albumId.isBlank()) return JmxResult.Failure(JmxError.Schema("albumId 为空", field = "albumId"))
        val data = when (
            val result = apiClient.requestJson(
                apiRequest(ApiRoute.Forum) {
                    queryAtLeast("page", page, minimum = 1)
                    query("aid", albumId)
                    query("mode", mode)
                }
            )
        ) {
            is JmxResult.Success -> result.value
            is JmxResult.Failure -> return result
        }
        val root = data.asObjectOrNull()
            ?: return JmxResult.Failure(JmxError.Schema("forum data 不是对象"))
        return JmxResult.Success(root.toCommentPage())
    }

    suspend fun commentAlbum(
        albumId: String,
        content: String,
        status: String? = null,
        commentId: String? = null
    ): JmxResult<ActionResult> {
        val normalizedAlbumId = albumId.trim()
        val normalizedContent = content.trim()
        if (normalizedAlbumId.isBlank()) return JmxResult.Failure(JmxError.Schema("albumId 为空", field = "albumId"))
        if (normalizedContent.isBlank()) return JmxResult.Failure(JmxError.Schema("评论内容为空", field = "comment"))
        val normalizedCommentId = commentId?.trim()?.takeIf { it.isNotEmpty() && it != "0" }
        return action(
            ApiRoute.Comment,
            form = {
                form("comment", normalizedContent)
                form("aid", normalizedAlbumId)
                if (!status.isNullOrBlank()) form("status", status.trim())
                if (normalizedCommentId != null) form("comment_id", normalizedCommentId)
            }
        )
    }

    private suspend fun action(
        route: ApiRoute,
        form: dev.jmx.client.core.network.ApiRequestBuilder.() -> Unit
    ): JmxResult<ActionResult> {
        val data = when (
            val result = apiClient.requestJson(
                apiRequest(route) {
                    if (route == ApiRoute.Comment) {
                        header(dev.jmx.client.core.network.JmxHttpClient.HEADER_NO_RETRY, "1")
                    }
                    form()
                }
            )
        ) {
            is JmxResult.Success -> result.value
            is JmxResult.Failure -> return result
        }
        val root = data.asObjectOrNull()
            ?: return JmxResult.Failure(JmxError.Schema("${route.path} data 不是对象"))
        return JmxResult.Success(root.toActionResult())
    }
}

internal fun ActionResult.requireFavoriteSuccess(): JmxResult<ActionResult> =
    if (status?.trim()?.equals("ok", ignoreCase = true) == true) JmxResult.Success(this)
    else JmxResult.Failure(JmxError.Schema(message ?: "收藏操作未得到服务端确认", field = "status"))

fun ActionResult.createdFolderIdOrNull(): String? {
    val candidates = listOf("folder_id", "folderId", "id", "FID", "fid")
    for (key in candidates) {
        val value = raw[key] ?: continue
        val text = when (value) {
            is Number -> value.toLong().takeIf { it > 0L }?.toString()
            is String -> value.trim().toIntOrNull()?.takeIf { it > 0 }?.toString()
            else -> null
        }
        if (text != null) return text
    }
    return null
}
