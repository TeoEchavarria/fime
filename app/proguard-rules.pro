# Reglas de R8 para el build de release (isMinifyEnabled = true).
#
# La mayor parte del trabajo ya la hacen las reglas que traen las propias
# librerías (Room, Compose, AndroidX publican las suyas). Aquí sólo va lo que
# depende de esta app.

# --- Trazas de error legibles --------------------------------------------
# Sin esto los stack traces de Play Console llegan con líneas ofuscadas y no se
# puede localizar el fallo. El mapping.txt se sube junto al AAB.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# --- Room -----------------------------------------------------------------
# Room genera el código de acceso en tiempo de compilación, así que no necesita
# reflexión salvo para localizar la implementación del @Database por nombre.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep @androidx.room.Entity class * { *; }
-dontwarn androidx.room.paging.**

# --- Parser de extractos --------------------------------------------------
# El importador lee JSON con org.json, que es parte del sistema y no reflexiona
# sobre las clases de la app. Si algún día se añade un parser por reflexión
# (Gson, kotlinx.serialization…), sus modelos hay que mantenerlos aquí.

# --- Kotlin ---------------------------------------------------------------
-dontwarn kotlinx.coroutines.**
