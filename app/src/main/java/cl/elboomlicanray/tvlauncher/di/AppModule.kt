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
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

private val dnsExecutor: ExecutorService = Executors.newCachedThreadPool { runnable ->
    Thread(runnable, "ElBoom-DnsResolver").apply { isDaemon = true }
}

/**
 * DNS con límite estricto de 2.2s para evitar que getaddrinfo bloquee hilos IO 15-20s
 * cuando el televisor está conectado a un router sin salida a internet.
 */
private object BoundedDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val future = dnsExecutor.submit(Callable {
            Dns.SYSTEM.lookup(hostname)
        })
        return try {
            future.get(2200L, TimeUnit.MILLISECONDS)
        } catch (t: Throwable) {
            future.cancel(true)
            throw UnknownHostException("DNS timeout o sin red para $hostname").initCause(t)
        }
    }
}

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
                .dns(BoundedDns)
                .connectionPool(ConnectionPool(8, 3, TimeUnit.MINUTES))
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(6, TimeUnit.SECONDS)
                .writeTimeout(6, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }
    }
}
