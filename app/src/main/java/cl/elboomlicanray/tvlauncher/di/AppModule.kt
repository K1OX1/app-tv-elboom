package cl.elboomlicanray.tvlauncher.di

import cl.elboomlicanray.tvlauncher.data.repository.AppRepository
import cl.elboomlicanray.tvlauncher.data.repository.AppRepositoryImpl
import cl.elboomlicanray.tvlauncher.data.security.PersistentCookieJar
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class AppModule {

    @Binds
    @Singleton
    abstract fun bindAppRepository(
        appRepositoryImpl: AppRepositoryImpl
    ): AppRepository

    companion object {
        @Provides
        @Singleton
        fun provideOkHttpClient(
            persistentCookieJar: PersistentCookieJar
        ): OkHttpClient {
            return OkHttpClient.Builder()
                .cookieJar(persistentCookieJar)
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .writeTimeout(8, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }
    }
}
