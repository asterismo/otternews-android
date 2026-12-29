# Solo para la versión «reducida»: lo que usan las pruebas desde afuera de la app.
# A propósito no nombra las bibliotecas de OpenPGP: eso es lo que hay que probar.
-keep class io.github.asterismo.** { *; }
-keep class kotlin.** { *; }
-keep class kotlinx.** { *; }
-keep class androidx.** { *; }
-keep class com.google.common.** { *; }
-dontwarn **
