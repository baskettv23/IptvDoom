package com.iptvdoom.app.di

import android.content.Context
import androidx.room.Room
import com.iptvdoom.app.data.db.AppDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "iptvdoom.db")
            // Migraciones explícitas: conservan listas, favoritos e historial
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5)
            .fallbackToDestructiveMigration()
            .build()

    /**
     * Cliente HTTP compartido por la carga de listas, EPG y el reproductor.
     * Timeouts generosos: las listas Xtream grandes pueden tardar.
     */
    @Provides
    @Singleton
    fun provideOkHttp(@ApplicationContext context: Context): OkHttpClient = OkHttpClient.Builder()
        // Caché en disco: catálogos de TMDb y Explorar salen al instante al volver a abrir
        .cache(okhttp3.Cache(context.cacheDir.resolve("http"), 80L * 1024 * 1024))
        .addNetworkInterceptor { chain ->
            val req = chain.request()
            val resp = chain.proceed(req)
            if (req.method == "GET" && resp.isSuccessful && req.url.host == "api.themoviedb.org")
                resp.newBuilder().removeHeader("Pragma").header("Cache-Control", "public, max-age=21600").build()
            else resp
        }
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
        .build()
}
