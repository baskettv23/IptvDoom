# Reglas R8 para IptvDoom.
# Media3, Room, Hilt y OkHttp traen sus propias reglas consumer; aquí solo
# lo que la app necesita conservar.

# Modelos que se leen por reflexión al serializar ajustes/depuración
-keep class com.iptvdoom.app.data.db.entity.** { *; }

# OkHttp: advertencias opcionales de plataformas
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# NanoHTTPD (servidor local del QR)
-keep class fi.iki.elonen.** { *; }
-dontwarn fi.iki.elonen.**

# Puente JS de los plugins de Nuvio
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# libtorrent4j: el código nativo (JNI/SWIG) busca estas clases por su nombre;
# si R8 las renombra o quita, el torrent falla con "org.libtorrent4j.swig.…"
-keep class org.libtorrent4j.** { *; }
-keepclassmembers class org.libtorrent4j.** { *; }
-dontwarn org.libtorrent4j.**
