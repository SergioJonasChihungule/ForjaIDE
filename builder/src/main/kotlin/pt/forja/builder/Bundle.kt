package pt.forja.builder

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Android App Bundle com um só módulo, `base`, a partir do que iria no APK com os recursos em protobuf. */
class Bundle(file: File) : AutoCloseable {
    private val zip: ZipOutputStream
    private val seen = HashSet<String>()
    private val abis = java.util.TreeSet<String>()
    init { file.absoluteFile.parentFile.mkdirs(); zip = ZipOutputStream(file.outputStream().buffered()).apply { setLevel(9) } }

    fun put(name: String, data: ByteArray) {
        val to = when {
            name == "AndroidManifest.xml" -> "base/manifest/AndroidManifest.xml"
            name == "resources.pb" || name.startsWith("res/") || name.startsWith("assets/") -> "base/$name"
            name.startsWith("lib/") -> { abis.add(name.split('/')[1]); "base/$name" }
            Regex("classes\\d*\\.dex").matches(name) -> "base/dex/$name"
            else -> "base/root/$name"
        }
        write(to, data)
    }
    private fun write(n: String, b: ByteArray) { if (seen.add(n)) { zip.putNextEntry(ZipEntry(n).apply { time = 315532800000L }); zip.write(b); zip.closeEntry() } }

    override fun close() {
        // NativeLibraries { directory { path = 1, targeting = 2 { abi = 1 { alias = 1 } } } }
        if (abis.isNotEmpty()) write("base/native.pb", abis.filter { it in ABIS }.map { a -> field(1, field(1, "lib/$a".toByteArray()) + field(2, field(1, byteArrayOf(8, ABIS[a]!!.toByte())))) }.fold(ByteArray(0)) { a, b -> a + b })
        // BundleConfig { bundletool = 1 { version = 2 } }
        write("BundleConfig.pb", field(1, field(2, BUNDLETOOL.toByteArray())))
        zip.close()
    }

    companion object {
        private const val BUNDLETOOL = "1.17.1"
        private val ABIS = mapOf("armeabi" to 1, "armeabi-v7a" to 2, "arm64-v8a" to 3, "x86" to 4, "x86_64" to 5, "riscv64" to 8)
        /** Um campo protobuf com comprimento à frente. */
        fun field(n: Int, b: ByteArray): ByteArray = ByteArrayOutputStream().apply { write(n shl 3 or 2); var l = b.size; while (l > 127) { write(l and 127 or 128); l = l ushr 7 }; write(l); write(b) }.toByteArray()
    }
}

/** As regras do proguard-android-optimize.txt e as das bibliotecas incluídas na Forja, que só trazem as classes. */
internal const val RULES = """-dontwarn **
-allowaccessmodification
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable,RuntimeVisibleAnnotations,AnnotationDefault
-renamesourcefileattribute SourceFile
-keepclasseswithmembernames,includedescriptorclasses class * { native <methods>; }
-keepclassmembers enum * { public static **[] values(); public static ** valueOf(java.lang.String); }
-keepclassmembers class * implements android.os.Parcelable { public static final ** CREATOR; }
-keep class androidx.annotation.Keep
-keep @androidx.annotation.Keep class * { *; }
-keepclasseswithmembers class * { @androidx.annotation.Keep <methods>; }
-keepclasseswithmembers class * { @androidx.annotation.Keep <fields>; }
-keepclasseswithmembers class * { @androidx.annotation.Keep <init>(...); }
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }
-keepclassmembers,allowobfuscation class * extends androidx.lifecycle.ViewModel { <init>(...); }
-keepclassmembers class androidx.lifecycle.Lifecycle${'$'}State { <fields>; }
-keep class * implements androidx.lifecycle.GeneratedAdapter { <init>(...); }
-keepclassmembers class * { @androidx.lifecycle.OnLifecycleEvent *; }
-keepclasseswithmembers,allowobfuscation class * extends androidx.savedstate.SavedStateRegistry${'$'}AutoRecreated { <init>(); }
-keep class * extends androidx.startup.Initializer { <init>(); }
-keep class * implements androidx.startup.Initializer { <init>(); }
-keepclassmembers class androidx.compose.ui.platform.ViewLayerContainer { protected void dispatchGetDisplayList(); }
-keepclassmembers class androidx.compose.ui.platform.AndroidComposeView { android.view.View findViewByAccessibilityIdTraversal(int); }
-keepnames class * extends androidx.navigation.Navigator
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keepclassmembers class kotlinx.coroutines.** { volatile <fields>; }
-keepclassmembers class kotlin.coroutines.SafeContinuation { volatile <fields>; }
"""
