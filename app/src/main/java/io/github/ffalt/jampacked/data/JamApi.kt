package io.github.ffalt.jampacked.data

import io.github.ffalt.jampacked.di.PlainHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class SessionUser(
    val id: String,
    val name: String,
    val roles: UserRoles = UserRoles()
)

@Serializable
data class SessionResponse(
    val version: String,
    val jwt: String? = null,
    val refreshToken: String? = null,
    val user: SessionUser? = null,
    @SerialName("allowedCookieDomains") val allowedCookieDomains: List<String>? = null
)

@Serializable
private data class LoginRequest(
    val client: String,
    val username: String,
    val password: String,
    val jwt: Boolean
)

@Serializable
private data class RefreshRequest(
    val refreshToken: String
)

@Singleton
class JamApi
    @Inject
    constructor(
        @PlainHttp private val http: OkHttpClient
    ) {
        private val json = Json { ignoreUnknownKeys = true }

        suspend fun login(
            server: String,
            username: String,
            password: String
        ): JamSession =
            withContext(Dispatchers.IO) {
                val body = json.encodeToString(LoginRequest(JamSession.CLIENT_NAME, username, password, jwt = true))
                http.newCall(authRequest(server, "login", body)).execute().use { response ->
                    val text = response.body.string()
                    if (!response.isSuccessful) {
                        error("Login failed (HTTP ${response.code}): ${text.take(200)}")
                    }
                    parseSession(server, text)
                }
            }

        /** Blocking, for OkHttp's authenticator. Null when the server refuses the refresh token. */
        fun refresh(
            server: String,
            refreshToken: String
        ): JamSession? {
            val body = json.encodeToString(RefreshRequest(refreshToken))
            return http.newCall(authRequest(server, "refresh", body)).execute().use { response ->
                if (response.code == HTTP_UNAUTHORIZED) return null
                if (!response.isSuccessful) throw IOException("Token refresh failed (HTTP ${response.code})")
                val text = response.body.string()
                // OkHttp only survives an IOException here; anything else crashes the app.
                runCatching { parseSession(server, text) }
                    .getOrElse { throw IOException("Invalid token refresh response", it) }
            }
        }

        private fun authRequest(
            server: String,
            action: String,
            body: String
        ): Request =
            Request
                .Builder()
                .url("$server${JamSession.API}/auth/$action")
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()

        private fun parseSession(
            server: String,
            text: String
        ): JamSession {
            val session = json.decodeFromString<SessionResponse>(text)
            val user = session.user ?: error("Invalid server response: no user")
            val token = session.jwt ?: error("Invalid server response: no token")
            return JamSession(
                server = server,
                token = token,
                userId = user.id,
                userName = user.name,
                roles = user.roles,
                refreshToken = session.refreshToken
            )
        }

        private companion object {
            const val HTTP_UNAUTHORIZED = 401
        }
    }
