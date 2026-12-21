package io.github.ffalt.jampacked.data

import io.github.ffalt.jampacked.data.auth.AuthRepository
import okhttp3.Authenticator
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TokenAuthenticator
    @Inject
    constructor(
        private val auth: AuthRepository
    ) : Authenticator {
        override fun authenticate(
            route: Route?,
            response: Response
        ): Request? {
            if (response.priorResponse?.code == response.code) return null
            val rejected = response.request.header("Authorization")?.removePrefix("Bearer ") ?: return null
            val token = auth.renewToken(rejected) ?: return null
            return response.request
                .newBuilder()
                .header("Authorization", "Bearer $token")
                .build()
        }
    }
