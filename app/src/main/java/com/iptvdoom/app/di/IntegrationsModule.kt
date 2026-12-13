package com.iptvdoom.app.di

import com.iptvdoom.app.data.integrations.omdb.OmdbProvider
import com.iptvdoom.app.data.integrations.realdebrid.RealDebridService
import com.iptvdoom.app.data.integrations.tmdb.TmdbProvider
import com.iptvdoom.app.data.integrations.tmdb.TmdbCatalogProvider
import com.iptvdoom.app.data.integrations.stremio.AddonRepository
import com.iptvdoom.app.data.integrations.nuvio.NuvioRepository
import com.iptvdoom.app.domain.integrations.ContentSourceProvider
import com.iptvdoom.app.data.integrations.torbox.TorBoxService
import com.iptvdoom.app.data.integrations.trakt.TraktService
import com.iptvdoom.app.domain.integrations.DebridService
import com.iptvdoom.app.domain.integrations.MetadataProvider
import com.iptvdoom.app.domain.integrations.TrackingService
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet

/**
 * Registro de integraciones. Cada servicio se enchufa a su interfaz de
 * dominio; el resto de la app recibe Set<DebridService>, Set<MetadataProvider>
 * o TrackingService sin conocer las implementaciones.
 * Para quitar un servicio basta con borrar su línea y su paquete.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class IntegrationsModule {

    @Binds @IntoSet
    abstract fun realDebrid(impl: RealDebridService): DebridService

    @Binds @IntoSet
    abstract fun torBox(impl: TorBoxService): DebridService

    @Binds @IntoSet
    abstract fun tmdb(impl: TmdbProvider): MetadataProvider

    @Binds @IntoSet
    abstract fun omdb(impl: OmdbProvider): MetadataProvider

    @Binds
    abstract fun tracking(impl: TraktService): TrackingService

    // Fuentes de catálogo/streams (pantalla Explorar)
    @Binds @IntoSet
    abstract fun tmdbCatalogs(impl: TmdbCatalogProvider): ContentSourceProvider

    @Binds @IntoSet
    abstract fun stremioAddons(impl: AddonRepository): ContentSourceProvider

    @Binds @IntoSet
    abstract fun nuvioPlugins(impl: NuvioRepository): ContentSourceProvider
}
