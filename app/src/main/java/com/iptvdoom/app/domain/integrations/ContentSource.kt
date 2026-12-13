package com.iptvdoom.app.domain.integrations

/**
 * Interfaz común de "proveedor de catálogo y streams". La implementan los
 * addons del protocolo Stremio y podría implementarla cualquier otra fuente
 * futura (p. ej. un servidor propio) sin tocar la interfaz de usuario.
 */
interface ContentSource {
    /** Identificador estable (para addons: la URL del manifiesto). */
    val sourceId: String
    val name: String
    val logo: String?

    /** Catálogos que ofrece (vacío si solo da metadatos o streams). */
    fun catalogs(): List<CatalogRef>
    /**
     * Página de un catálogo. [filters] usa los nombres de [CatalogRef.filters]
     * (p. ej. genre, year, sort). [skip] = elementos ya cargados (paginación).
     * Lista vacía = no hay más.
     */
    suspend fun catalog(
        ref: CatalogRef, search: String? = null, filters: Map<String, String> = emptyMap(), skip: Int = 0,
    ): List<MetaPreview>

    fun supportsMeta(type: String, id: String): Boolean
    suspend fun meta(type: String, id: String): MetaDetail?

    fun supportsStreams(type: String, id: String): Boolean
    suspend fun streams(type: String, id: String): List<StreamOption>
}

/**
 * Registro de fuentes: cada módulo (addons Stremio, TMDb…) aporta las suyas.
 * [priority] menor = aparece antes y se consulta primero para las fichas.
 */
interface ContentSourceProvider {
    val priority: Int
    suspend fun sources(): List<ContentSource>
}

/** Un catálogo concreto de una fuente. */
data class CatalogRef(
    val sourceId: String,
    val sourceName: String,
    /** movie, series, channel, tv… */
    val type: String,
    val id: String,
    val name: String,
    val searchable: Boolean,
    /** El catálogo exige un parámetro (search/genre) para responder. */
    val requiresExtra: Boolean,
    /** Filtros que admite (género, año, orden…). */
    val filters: List<CatalogFilter> = emptyList(),
)

/** Filtro de catálogo: nombre del parámetro y opciones (valor → etiqueta). */
data class CatalogFilter(val name: String, val label: String, val options: List<Pair<String, String>>)

/** Elemento resumido de un catálogo. */
data class MetaPreview(
    val id: String,
    val type: String,
    val name: String,
    val poster: String?,
    val landscape: Boolean,
    val description: String?,
    val releaseInfo: String?,
    val rating: String?,
)

/** Episodio o vídeo dentro de una ficha (series). */
data class MetaVideo(
    val id: String,
    val title: String,
    val season: Int?,
    val episode: Int?,
    val released: String?,
    val thumbnail: String?,
    val overview: String?,
)

/** Ficha completa. */
data class MetaDetail(
    val id: String,
    val type: String,
    val name: String,
    val poster: String?,
    val background: String?,
    val logo: String?,
    val description: String?,
    val releaseInfo: String?,
    val rating: String?,
    val genres: List<String>,
    val runtime: String?,
    val videos: List<MetaVideo>,
    val sourceName: String,
    /** Series: estado en TMDb ("Returning Series", "Ended"…). */
    val status: String? = null,
    val nextEpisode: MetaVideo? = null,
    val lastEpisode: MetaVideo? = null,
)

/** Cómo se obtiene el vídeo. */
sealed interface StreamTarget {
    /** HTTP(S) reproducible directamente, con cabeceras opcionales. */
    data class Url(val url: String, val headers: Map<String, String>) : StreamTarget
    /** Torrent: se resuelve con un servicio debrid (no hay P2P en la app). */
    data class Torrent(val infoHash: String, val fileIdx: Int?, val trackers: List<String>) : StreamTarget
    /** Se abre fuera de la app (web o YouTube). */
    data class External(val url: String) : StreamTarget
}

data class StreamOption(
    val sourceName: String,
    val title: String,
    val description: String?,
    val target: StreamTarget,
    /** Nombre de archivo sugerido por el addon (ayuda a elegir dentro de un torrent). */
    val filename: String?,
    val notWebReady: Boolean,
)
