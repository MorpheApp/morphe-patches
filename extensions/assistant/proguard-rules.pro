-keepattributes *
-keep class app.morphe.** {
  *;
}
# Guava comes in whole with androidx.javascriptengine and is left to shrinking.
-keep class com.google.protobuf.** {
  *;
}
# Gson and Kotlin class names are not kept: the patcher keeps the app's class where a name is in
# both, and the app's Gson and kotlin.jvm.functions classes do not match the ones bundled here.
-dontwarn java.lang.reflect.AnnotatedType
-dontwarn javax.lang.model.element.Modifier
-keep,allowobfuscation @com.google.android.apps.common.proguard.UsedBy* class * { <init>(); }
-keepclassmembers,allowobfuscation class * { @com.google.android.apps.common.proguard.UsedBy* *; }
-keep,allowobfuscation class * implements com.google.firebase.components.ComponentRegistrar
-keepclassmembers class * extends com.google.android.gms.internal.mlkit_genai_prompt.zzbaa { <fields>; }
-keepclassmembers class * extends com.google.android.gms.internal.mlkit_genai_speech.zzaeb { <fields>; }
-keepclassmembers class com.google.android.gms.internal.mlkit_genai_speech.** { <init>(); }
-keepclassmembers class com.google.android.gms.internal.mlkit_vision_text_common.** { <init>(); }
-keepclassmembers class com.google.android.gms.common.api.internal.BasePendingResult { com.google.android.gms.common.api.internal.BasePendingResult$ReleasableResultGuardian mResultGuardian; }
-keepclassmembers public class com.google.android.gms.common.internal.safeparcel.SafeParcelable { public static final *** NULL; }
# The LiteRT-LM native library binds its methods and reads its config, callback and result
# classes through JNI by name, including getters no Java code calls, so all of it is kept as is.
-keep class com.google.ai.edge.litertlm.** { *; }
-repackageclasses 'app.morphe.extension.assistant.lib'
-allowaccessmodification
-classobfuscationdictionary obfuscation-dictionary.txt
-packageobfuscationdictionary obfuscation-dictionary.txt
-dontwarn **
