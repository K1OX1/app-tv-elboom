package cl.elboomlicanray.tvlauncher.di

import cl.elboomlicanray.tvlauncher.data.repository.AppRepository
import cl.elboomlicanray.tvlauncher.data.repository.AppRepositoryImpl
import cl.elboomlicanray.tvlauncher.data.security.PersistentCookieJar
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.ConnectionPool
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
                .connectionPool(ConnectionPool(8, 3, TimeUnit.MINUTES))
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(6, TimeUnit.SECONDS)
                .writeTimeout(6, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }
    }
}
