package io.github.ffalt.jampacked.data.auth

import io.github.ffalt.jampacked.data.JamSession
import kotlinx.serialization.Serializable

@Serializable
data class LastLogin(
    val server: String,
    val userName: String
)

interface AuthStore {
    fun load(): JamSession?

    fun save(session: JamSession)

    fun clear()

    fun loadLastLogin(): LastLogin?

    fun saveLastLogin(login: LastLogin?)
}
