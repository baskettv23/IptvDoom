package com.iptvdoom.app.data.integrations.tmdb

import android.content.Context
import com.iptvdoom.app.data.integrations.TitleParser
import com.iptvdoom.app.data.repository.ChannelRepository
import com.iptvdoom.app.data.settings.SettingsRepository
import com.iptvdoom.app.domain.model.Channel
import com.iptvdoom.app.domain.model.ContentType
import com.iptvdoom.app.util.AppException
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

data class Saga(
    val id: Int, val name: String, val category: String, val poster: String?, val backdrop: String?,
)

data class SagaMovie(
    val tmdbId: Int, val title: String, val year: Int?, val poster: String?, val overview: String?,
    /** Película de tu lista IPTV con el mismo título (si la hay). */
    val inList: Channel?,
)

data class SagaDetail(val saga: Saga, val overview: String?, val movies: List<SagaMovie>)

/**
 * Colecciones de sagas de TMDb ("Harry Potter", "Rápidos y furiosos"…).
 * TMDb no tiene un listado de todas las colecciones, así que se parte de una
 * lista amplia de sagas conocidas que se buscan por nombre (resultado en
 * caché 30 días). Cada película se cruza con la lista IPTV activa.
 */
@Singleton
class SagaRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tmdb: TmdbProvider,
    private val channels: ChannelRepository,
    private val settings: SettingsRepository,
) {
    private val img = "https://image.tmdb.org/t/p"
    private val cacheFile get() = File(context.filesDir, "sagas_cache_v1.json")
    private val ttl = 30L * 24 * 3600_000
    @Volatile private var memory: List<Saga>? = null

    suspend fun isConfigured() = tmdb.isConfigured()

    suspend fun sagas(force: Boolean = false, onProgress: (Int, Int) -> Unit = { _, _ -> }): List<Saga> {
        if (!tmdb.isConfigured()) throw AppException("Las sagas vienen de TMDb: añade tu clave de TMDb en Servicios.")
        if (!force) memory?.let { return it }
        if (!force) readCache()?.let { memory = it; return it }
        val all = SagaCatalog.entries
        val done = AtomicInteger(0)
        val gate = Semaphore(8)
        val found = coroutineScope {
            all.map { (category, query) ->
                async {
                    gate.withPermit {
                        val r = runCatching { searchOne(query, category) }.getOrNull()
                        onProgress(done.incrementAndGet(), all.size)
                        r
                    }
                }
            }.awaitAll()
        }.filterNotNull().distinctBy { it.id }
        if (found.isEmpty()) throw AppException("TMDb no devolvió ninguna saga. Revisa tu conexión o la clave de TMDb.")
        memory = found
        writeCache(found)
        return found
    }

    private suspend fun searchOne(query: String, category: String): Saga? {
        val q = if (query.contains("Collection", true)) query else "$query Collection"
        val res = tmdb.request("/search/collection", mapOf("query" to q, "language" to "es-ES"))
            .optJSONArray("results") ?: return null
        val list = (0 until res.length()).mapNotNull { res.optJSONObject(it) }
        if (list.isEmpty()) return null
        val best = list.firstOrNull { it.optString("original_name").equals(q, true) }
            ?: list.firstOrNull { norm(it.optString("original_name")).startsWith(norm(query)) }
            ?: list.firstOrNull { norm(it.optString("original_name")).contains(norm(query)) }
            ?: return null // nada parecido: mejor no mostrar una saga equivocada
        return Saga(
            id = best.optInt("id"),
            name = best.optString("name").ifBlank { best.optString("original_name") }
                .removeSuffix(" - Colección").removeSuffix(" (Colección)").removePrefix("Colección ").removePrefix("Saga ")
                .let { cleanName(it) },
            category = category,
            poster = best.optString("poster_path").takeIf { it.startsWith("/") }?.let { "$img/w342$it" },
            backdrop = best.optString("backdrop_path").takeIf { it.startsWith("/") }?.let { "$img/w1280$it" },
        )
    }

    private fun cleanName(n: String) = n.replace(Regex("""(?i)\s*[-–:]?\s*(colecci[oó]n|collection)\s*$"""), "")
        .replace(Regex("""(?i)^(colecci[oó]n|saga)\s+(de\s+)?"""), "").trim()

    suspend fun detail(id: Int, known: Saga?): SagaDetail {
        val d = tmdb.request("/collection/$id", mapOf("language" to "es-ES"))
        val saga = known ?: Saga(
            id, cleanName(d.optString("name")), "",
            d.optString("poster_path").takeIf { it.startsWith("/") }?.let { "$img/w342$it" },
            d.optString("backdrop_path").takeIf { it.startsWith("/") }?.let { "$img/w1280$it" },
        )
        val parts = d.optJSONArray("parts") ?: JSONArray()
        val movies = (0 until parts.length()).mapNotNull { parts.optJSONObject(it) }
            .map { p ->
                SagaMovie(
                    tmdbId = p.optInt("id"),
                    title = p.optString("title").ifBlank { p.optString("original_title") },
                    year = p.optString("release_date").take(4).toIntOrNull(),
                    poster = p.optString("poster_path").takeIf { it.startsWith("/") }?.let { "$img/w342$it" },
                    overview = p.optString("overview").takeIf { it.isNotBlank() },
                    inList = null,
                ) to p.optString("original_title")
            }
            // Por fecha de estreno; las que aún no tienen fecha, al final
            .sortedWith(compareBy({ it.first.year == null }, { it.first.year ?: 0 }))
        val pid = settings.current().activePlaylistId
        val withList = movies.map { (m, original) -> m.copy(inList = if (pid > 0) matchInList(pid, m, original) else null) }
        return SagaDetail(saga.copy(name = saga.name.ifBlank { cleanName(d.optString("name")) }), d.optString("overview").takeIf { it.isNotBlank() }, withList)
    }

    /** Busca la película en la lista IPTV por título (español u original) y año. */
    private suspend fun matchInList(pid: Long, m: SagaMovie, original: String): Channel? {
        for (title in listOf(m.title, original).filter { it.isNotBlank() }.distinct()) {
            val core = title.substringBefore(':').trim().take(40)
            if (core.length < 2) continue
            val candidates = runCatching { channels.channels(pid, ContentType.MOVIE, null, core, null, null).first() }.getOrNull().orEmpty()
            val target = norm(title)
            val hit = candidates.firstOrNull { c ->
                val (t, y) = TitleParser.parse(c.name)
                norm(t) == target && (y == null || m.year == null || kotlin.math.abs(y - m.year) <= 1)
            }
            if (hit != null) return hit
        }
        return null
    }

    private fun norm(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9]+"), " ").trim()

    private suspend fun readCache(): List<Saga>? = withContext(Dispatchers.IO) {
        runCatching {
            val f = cacheFile
            if (!f.exists() || System.currentTimeMillis() - f.lastModified() > ttl) return@runCatching null
            val arr = JSONArray(f.readText())
            (0 until arr.length()).map { arr.getJSONObject(it) }.map {
                Saga(it.getInt("id"), it.getString("name"), it.getString("category"),
                    it.optString("poster").ifBlank { null }, it.optString("backdrop").ifBlank { null })
            }.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    private suspend fun writeCache(list: List<Saga>) = withContext(Dispatchers.IO) {
        runCatching {
            val arr = JSONArray()
            list.forEach {
                arr.put(JSONObject().put("id", it.id).put("name", it.name).put("category", it.category)
                    .put("poster", it.poster ?: "").put("backdrop", it.backdrop ?: ""))
            }
            cacheFile.writeText(arr.toString())
        }
    }
}

/** Sagas conocidas por categoría (nombre en inglés tal como está en TMDb). */
object SagaCatalog {
    private val data = linkedMapOf(
        "Superhéroes" to listOf(
            "The Avengers", "Iron Man", "Captain America", "Thor", "Guardians of the Galaxy", "Ant-Man",
            "Black Panther", "Doctor Strange", "Spider-Man", "The Amazing Spider-Man", "Spider-Man (Avengers)",
            "Spider-Man: Spider-Verse", "Venom", "Deadpool", "X-Men", "The Wolverine", "Fantastic Four",
            "The Dark Knight", "Batman", "Superman", "Man of Steel", "Aquaman", "Shazam!", "Wonder Woman",
            "Kick-Ass", "Hellboy", "Blade", "The Incredible Hulk", "Captain Marvel", "The Crow",
        ),
        "Acción" to listOf(
            "The Fast and the Furious", "Mission: Impossible", "John Wick", "James Bond", "Bourne",
            "Die Hard", "Rambo", "Rocky", "Creed", "Lethal Weapon", "Bad Boys", "Rush Hour", "Taken",
            "The Expendables", "The Transporter", "Kill Bill", "Kingsman", "Mad Max", "The Equalizer",
            "Jack Reacher", "Olympus Has Fallen", "xXx", "Crank", "Ip Man", "The Raid", "Sicario",
            "Escape Plan", "Top Gun", "Beverly Hills Cop", "Dirty Harry", "Missing in Action", "Universal Soldier",
            "Kickboxer", "Bloodsport", "Undisputed", "Machete", "Shanghai Noon", "Taxi", "Hard Target",
            "Extraction", "Nobody", "Atomic Blonde", "Death Wish", "Commando", "Under Siege", "The Mechanic",
            "Hitman", "Underworld", "Riddick", "Resident Evil", "Tomb Raider", "Mortal Kombat", "Point Break",
        ),
        "Aventura" to listOf(
            "Indiana Jones", "Pirates of the Caribbean", "Jurassic Park", "The Mummy", "National Treasure",
            "Jumanji", "Night at the Museum", "Romancing the Stone", "The Karate Kid", "Rush Hour",
            "Ocean's", "Sherlock Holmes", "Now You See Me", "The Hunger Games", "Divergent",
            "The Maze Runner", "Twilight", "Percy Jackson", "Journey to the Center of the Earth", "Free Willy",
            "Beethoven", "Herbie", "Spy Kids", "The Mighty Ducks", "Space Jam", "Paddington", "Sonic the Hedgehog",
            "Teenage Mutant Ninja Turtles", "Power Rangers", "Scooby-Doo", "Garfield", "Stuart Little",
            "Alvin and the Chipmunks", "The Smurfs", "Home Alone", "The Goonies", "King Kong", "Godzilla",
            "Monsterverse", "Planet of the Apes", "Rise of the Planet of the Apes",
        ),
        "Ciencia ficción y fantasía" to listOf(
            "Star Wars", "The Lord of the Rings", "The Hobbit", "Harry Potter", "Fantastic Beasts",
            "The Matrix", "Back to the Future", "Avatar", "Dune", "Star Trek", "Star Trek: The Original Series",
            "The Chronicles of Narnia", "Men in Black", "Ghostbusters", "Independence Day", "Tron",
            "Blade Runner", "Pacific Rim", "Transformers", "The Terminator", "Alien", "Predator", "RoboCop",
            "Total Recall", "Cloverfield", "Tremors", "The Fly", "Bill & Ted", "Honey, I Shrunk the Kids",
            "Mad Max", "Riddick", "Highlander", "Conan", "The Neverending Story", "Maleficent", "Alice in Wonderland",
            "Snow White and the Huntsman", "Pitch Black", "Death Race", "The Purge",
        ),
        "Animación" to listOf(
            "Toy Story", "Shrek", "Ice Age", "Despicable Me", "Minions", "Kung Fu Panda", "How to Train Your Dragon",
            "Madagascar", "Cars", "Finding Nemo", "The Incredibles", "Frozen", "Monsters, Inc.",
            "Hotel Transylvania", "The Lion King", "Cloudy with a Chance of Meatballs", "Rio", "The Lego Movie",
            "Zootopia", "Moana", "Inside Out", "Puss in Boots", "Sing", "The Secret Life of Pets", "Trolls",
            "The Croods", "Wreck-It Ralph", "Happy Feet", "Open Season", "Planes", "Tinker Bell",
            "The Land Before Time", "Aladdin", "The Little Mermaid", "Beauty and the Beast", "Pocahontas",
            "Mulan", "Bambi", "The Jungle Book", "Lilo & Stitch", "Brother Bear", "Tarzan", "The Fox and the Hound",
            "Cinderella", "Peter Pan", "Lady and the Tramp", "101 Dalmatians", "The Hunchback of Notre Dame",
            "Atlantis", "Kung Fu Panda", "Spirit", "Kung Fu Panda", "Pokémon", "Dragon Ball Z", "Dragon Ball",
            "Detective Conan", "Naruto", "One Piece", "Doraemon", "Sailor Moon", "Barbie", "My Little Pony",
            "The Smurfs", "The SpongeBob Movie", "Despicable Me", "Rugrats", "Stuart Little", "Garfield",
            "Ralph Breaks the Internet",
            "Kung Fu Panda", "Hoodwinked", "Cats & Dogs", "Diary of a Wimpy Kid", "Asterix",
            "Tintin", "Gnomeo & Juliet", "Ice Age",
        ),
        "Terror" to listOf(
            "Saw", "Scream", "Halloween", "The Conjuring", "Annabelle", "The Nun", "Insidious",
            "Paranormal Activity", "Final Destination", "The Purge", "Child's Play", "A Nightmare on Elm Street",
            "Friday the 13th", "The Texas Chainsaw Massacre", "Evil Dead", "The Ring", "The Grudge", "Wrong Turn",
            "Hostel", "The Exorcist", "Jaws", "Poltergeist", "Sinister", "A Quiet Place", "It", "Hellraiser",
            "Candyman", "28 Days Later", "[REC]", "Cube", "Smile", "Terrifier", "The Strangers", "Don't Breathe",
            "Happy Death Day", "Fear Street", "Jeepers Creepers", "Leprechaun", "Critters", "Pet Sematary",
            "The Omen", "Psycho", "Phantasm", "The Amityville Horror", "Silent Hill", "The Descent",
            "The Hills Have Eyes", "Ouija", "Unfriended", "The Blair Witch", "Hannibal Lecter", "Underworld",
            "The Howling", "Gremlins", "Tremors", "Piranha", "Anaconda", "Lake Placid", "Species", "Alien vs. Predator",
            "Freddy vs. Jason", "Scary Movie", "Return of the Living Dead", "Night of the Living Dead",
            "Dawn of the Dead", "Zombieland", "Insidious", "Trick 'r Treat", "V/H/S",
            "The Collector", "The Boy", "The Possession", "The Devil's Rejects", "Wolf Creek",
        ),
        "Comedia" to listOf(
            "The Hangover", "American Pie", "Meet the Parents", "Night at the Museum", "Austin Powers",
            "Ace Ventura", "Pitch Perfect", "Ted", "21 Jump Street", "Grown Ups", "Horrible Bosses", "Anchorman",
            "Dumb and Dumber", "Daddy's Home", "Paul Blart: Mall Cop", "Big Momma's House", "Cheaper by the Dozen",
            "Legally Blonde", "Bridget Jones", "The Naked Gun", "Hot Shots!", "Wayne's World", "Johnny English",
            "Mr. Bean", "Bad Moms", "Bad Santa", "Police Academy", "Problem Child", "Look Who's Talking",
            "Analyze This", "Neighbors", "Zoolander", "Jackass", "Harold & Kumar", "Scary Movie", "Mean Girls",
            "Sister Act", "Father of the Bride", "Ghostbusters", "Beverly Hills Chihuahua", "Nanny McPhee",
            "Dr. Dolittle", "The Nutty Professor", "Shanghai Noon", "Rush Hour", "Men in Black", "Ted",
            "Kindergarten Cop", "Taxi", "Bring It On", "Coming to America", "Crocodile Dundee",
            "Ghostbusters", "Spy Kids", "Fun with Dick and Jane", "Barbershop", "Friday", "Ride Along",
            "Think Like a Man", "Madea", "Vacation", "National Lampoon's Vacation", "Weekend at Bernie's",
            "Revenge of the Nerds", "Porky's", "Airplane!", "Mrs. Doubtfire", "Home Alone", "Big Daddy",
        ),
        "Drama y crimen" to listOf(
            "The Godfather", "Before Sunrise", "Rocky", "The Karate Kid", "Step Up", "Magic Mike", "The Hunger Games",
            "Hannibal Lecter", "Wall Street", "Ocean's", "The Twilight Saga", "After",
            "The Kissing Booth", "To All the Boys", "Through My Window", "Three Steps Above Heaven", "Sex and the City",
            "The Best Man", "Daddy Day Care", "The Princess Diaries", "High School Musical", "Camp Rock",
            "Descendants", "Grease", "Dirty Dancing", "Mamma Mia!", "Pitch Perfect", "Rambo", "Creed",
            "Infernal Affairs", "Sin City", "The Boondock Saints",
            "Scarface",
            "Dirty Harry", "Lethal Weapon", "Death Wish", "48 Hrs.", "The French Connection", "Basic Instinct",
            "Wall Street", "Rocky", "Hoosiers", "The Mighty Ducks", "Major League", "The Sandlot", "Air Bud",
            "Lassie", "Benji", "Homeward Bound", "Babe", "Free Willy", "Dolphin Tale", "A Dog's Purpose",
            "Marley & Me", "Toy Story", "Twilight",
        ),
    )

    /** (categoría, nombre) sin repetir nombres. */
    val entries: List<Pair<String, String>> by lazy {
        val seen = HashSet<String>()
        data.flatMap { (cat, names) -> names.map { cat to it } }.filter { seen.add(it.second.lowercase()) }
    }

    val categories: List<String> get() = data.keys.toList()
}
