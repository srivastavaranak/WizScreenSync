# Add project specific ProGuard rules here.
# Keep WiZ network classes
-keep class com.wizscreensync.app.network.** { *; }
-keep class com.wizscreensync.app.service.** { *; }
-keepclassmembers class * extends android.os.Binder { *; }

# Keep data classes for JSON serialization
-keep class com.wizscreensync.app.color.SyncColor { *; }
-keep class com.wizscreensync.app.network.WizBulb { *; }

# Kotlin coroutines
-keep class kotlinx.coroutines.** { *; }

# Keep DataStore
-keep class androidx.datastore.** { *; }

# Compose
-keep class androidx.compose.** { *; }
