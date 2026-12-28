package dev.jmx.client.core.api

import dev.jmx.client.core.network.ApiEndpointManager
import dev.jmx.client.core.network.JmxApiClient
import dev.jmx.client.core.network.apiRequest
import dev.jmx.client.core.protocol.ApiRoute
import dev.jmx.client.core.result.JmxError
import dev.jmx.client.core.result.JmxResult
import dev.jmx.client.core.session.InMemoryCookieStore
import dev.jmx.client.core.session.SessionManager
import dev.jmx.client.core.session.StoreBackedCookieJar
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

data class IsolatedLoginResult(
    val session: LoginSession,
    val cookies: List<Cookie>,
    val sessionEndpoint: String?
)

class UserApi(
    private val apiClient: JmxApiClient,
    private val sessionManager: SessionManager,

    private val sessionSyncHosts: () -> List<String> = { emptyList() },

    private val endpointManager: ApiEndpointManager? = null
) {
    suspend fun authenticateIsolated(username: String, password: String): JmxResult<IsolatedLoginResult> {
        if (username.isBlank() || password.isBlank()) {
            return JmxResult.Failure(JmxError.Schema("用户名或密码为空"))
        }

        val temporaryCookieStore = InMemoryCookieStore()
        val tempSessionManager = SessionManager(temporaryCookieStore)
        val loginClient = apiClient.withCookieJar(StoreBackedCookieJar(temporaryCookieStore))
        val response = when (
            val result = loginClient.requestJsonResponse(
                apiRequest(ApiRoute.Login) {
                    form("username", username)
                    form("password", password)
                }
            )
        ) {
            is JmxResult.Success -> result.value
            is JmxResult.Failure -> return result
        }
        val root = response.data.asObjectOrNull()
            ?: return JmxResult.Failure(JmxError.Schema("login data 不是对象"))

        val avs = root.stringOrNull("s", "AVS", "avs")
        if (!avs.isNullOrBlank()) {
            when (val installed = tempSessionManager.installAvsCookie(response.exchange.requestUrl, avs)) {
                is JmxResult.Success -> Unit
                is JmxResult.Failure -> return installed
            }
        }
        val hosts = buildList {
            add(response.exchange.requestUrl)
            addAll(sessionSyncHosts())
        }.filter { it.isNotBlank() }.distinct()
        if (hosts.isNotEmpty()) {
            when (val replicated = tempSessionManager.syncAvsCookieToHostsIfPresent(hosts)) {
                is JmxResult.Success -> Unit
                is JmxResult.Failure -> return replicated
            }
        }
        val loginBase = response.exchange.requestUrl.toHttpUrlOrNull()
            ?.newBuilder()
            ?.encodedPath("/")
            ?.query(null)
            ?.fragment(null)
            ?.build()
            ?.toString()
        return JmxResult.Success(
            IsolatedLoginResult(
                session = LoginSession(
                    avs = avs,
                    profile = root.toUserProfile(),
                    raw = root.toRawMap()
                ),
                cookies = tempSessionManager.cookies(),
                sessionEndpoint = loginBase
            )
        )
    }

    suspend fun login(username: String, password: String): JmxResult<LoginSession> {
        val isolated = when (val result = authenticateIsolated(username, password)) {
            is JmxResult.Success -> result.value
            is JmxResult.Failure -> return result
        }
        sessionManager.replaceCookies(isolated.cookies)
        // 记住是哪台机器签发的这个会话。
        // 服务端把 AVS 绑定在签发它的域名上：同一个 AVS 换到别的域名请求 /favorite，
        // 回的是 401「請先登入會員」（已实测四台镜像全部如此）。上面的 AVS 同步
        // 只保证 cookie 送得出去，送到别处照样不认——所以选路必须跟着会话走。
        endpointManager?.let { manager ->
            if (!isolated.sessionEndpoint.isNullOrBlank()) {
                manager.useSessionEndpoint(isolated.sessionEndpoint)
            } else {
                manager.clearSessionEndpoint()
            }
        }
        return JmxResult.Success(isolated.session)
    }

    fun logout() {
        sessionManager.clear()
        // 只解开会话亲和，不动用户自己选的线路——那是设置项，不该被退出登录顺手清掉。
        endpointManager?.clearSessionEndpoint()
    }
}
