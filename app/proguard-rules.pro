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
