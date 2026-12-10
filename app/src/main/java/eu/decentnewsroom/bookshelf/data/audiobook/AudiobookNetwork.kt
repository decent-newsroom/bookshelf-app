package eu.decentnewsroom.bookshelf.data.audiobook

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import eu.decentnewsroom.bookshelf.data.connectivity.publicMediaClientBuilder
import java.io.IOException

@UnstableApi
internal fun audiobookNetwork(isOnline: () -> Boolean): DataSource.Factory = OkHttpDataSource.Factory(
    publicMediaClientBuilder(isOnline)
        .addInterceptor { chain ->
            val response = chain.proceed(chain.request())
            val contentType = response.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
            if (response.isSuccessful && (contentType?.startsWith("text/") == true || contentType in NON_AUDIO_TYPES)) {
                response.close()
                throw IOException("The download did not return an audio file.")
            }
            response
        }
        .build(),
)

private val NON_AUDIO_TYPES = setOf("application/json", "application/xml", "application/vnd.apple.mpegurl", "application/x-mpegurl")
