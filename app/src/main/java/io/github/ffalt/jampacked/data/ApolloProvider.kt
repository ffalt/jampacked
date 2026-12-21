package io.github.ffalt.jampacked.data

import com.apollographql.apollo.ApolloClient
import com.apollographql.apollo.network.okHttpClient
import io.github.ffalt.jampacked.data.auth.AuthRepository
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ApolloProvider
    @Inject
    constructor(
        private val auth: AuthRepository,
        private val http: OkHttpClient
    ) {
        private var cached: ApolloClient? = null
        private var cachedFor: String? = null

        @Synchronized
        fun client(): ApolloClient {
            val url = auth.session?.graphqlUrl ?: error("Not logged in")
            val existing = cached
            if (existing != null && cachedFor == url) return existing
            existing?.close()
            return ApolloClient
                .Builder()
                .serverUrl(url)
                .okHttpClient(
                    http
                        .newBuilder()
                        .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                        .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                        .build()
                )
                .build()
                .also {
                    cached = it
                    cachedFor = url
                }
        }

        @Synchronized
        fun close() {
            cached?.close()
            cached = null
            cachedFor = null
        }

        private companion object {
            const val TIMEOUT_SECONDS = 60L
        }
    }
