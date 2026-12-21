package io.github.ffalt.jampacked.data.auth

import io.github.ffalt.jampacked.data.JamApi
import io.github.ffalt.jampacked.data.JamSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

sealed interface AuthState {
    data object Unknown : AuthState

    data object LoggedOut : AuthState

    data class LoggedIn(
        val session: JamSession
    ) : AuthState
}

@Singleton
class AuthRepository
    @Inject
    constructor(
        private val api: JamApi,
        private val store: AuthStore,
        private val currentUser: CurrentUserSource
    ) {
        private val uiState = MutableStateFlow<AuthState>(AuthState.Unknown)
        val state: StateFlow<AuthState> = uiState.asStateFlow()
        val session: JamSession? get() = (uiState.value as? AuthState.LoggedIn)?.session
        val lastLogin: LastLogin? get() = store.loadLastLogin()
        private val refreshLock = Any()

        fun load() {
            val stored = store.load()
            uiState.value = if (stored != null) AuthState.LoggedIn(stored) else AuthState.LoggedOut
        }

        suspend fun login(
            server: String,
            username: String,
            password: String
        ): Result<JamSession> =
            runCatching { api.login(server.trimEnd('/'), username, password) }
                .onSuccess { loggedIn -> update { loggedIn } }

        /**
         * The token to retry with, or null when there is none. The refresh token
         * works only once, so concurrent callers wait and share a single refresh.
         */
        @Throws(IOException::class)
        fun renewToken(rejectedToken: String): String? =
            synchronized(refreshLock) {
                val current = session ?: return null
                if (current.token != rejectedToken) return current.token
                val refreshToken = current.refreshToken ?: return null
                val renewed = api.refresh(current.server, refreshToken)
                update { latest -> if (latest?.refreshToken == refreshToken) renewed ?: latest.expire() else latest }
                session?.token
            }

        suspend fun check(): Result<Unit> {
            val current = session ?: return Result.success(Unit)
            return when (val result = currentUser.fetch()) {
                is CurrentUser.TokenRejected -> {
                    update { latest -> latest?.expire() }
                    Result.success(Unit)
                }

                is CurrentUser.Unreachable -> {
                    Result.failure(result.error)
                }

                is CurrentUser.Known -> {
                    // The fetch may have renewed the tokens, so the roles go onto the latest session.
                    update { latest ->
                        if (latest?.userId == current.userId) latest.copy(roles = result.roles) else latest
                    }
                    Result.success(Unit)
                }
            }
        }

        fun logout() {
            update {
                store.saveLastLogin(null)
                null
            }
        }

        private fun JamSession.expire(): JamSession? {
            store.saveLastLogin(LastLogin(server, userName))
            return null
        }

        @Synchronized
        private fun update(change: (JamSession?) -> JamSession?) {
            val next = change(session)
            if (next != null) store.save(next) else store.clear()
            uiState.value = if (next != null) AuthState.LoggedIn(next) else AuthState.LoggedOut
        }
    }
