# Keep our app classes; the app package is tiny and this avoids reflection
# issues from AndroidViewModel/Compose entry points after shrinking.
-keep class io.infomenarik.studio.** { *; }

# OkHttp optional platform integrations that are not bundled.
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
