# Names are shortened (smaller APK). Crash reports from release builds are decoded with the
# mapping file BUILD.sh saves next to each APK (dist/<apk>.mapping.txt):
#   retrace dist/testtube<version>.apk.mapping.txt stacktrace.txt
-keepattributes Signature,EnclosingMethod,InnerClasses,*Annotation*,SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Enum settings are stored by name (AppSettings: theme, video cache, gestures) and read back with
# valueOf, so the constants keep their names or everyone's settings reset after an update.
-keepclassmembernames enum com.testtube.app.** { <fields>; }

# Gson models stored in MMKV and everything reachable from their fields. Gson reads fields by
# reflection, so R8 can't strip, merge, inline or rename them: a renamed field can't read what
# an earlier version stored. Records also keep their methods, since Gson reads a record through
# its accessors and canonical constructor. Only these are pinned, the rest is fully optimised.
# Add every new Gson-stored class here or it comes back empty in release.
-keep class com.testtube.app.downloader.core.history.DownloadRecord { <fields>; <init>(...); }
-keep enum com.testtube.app.downloader.core.history.DownloadStatus { *; }
-keep enum com.testtube.app.downloader.core.history.DownloadType { *; }
-keep class com.testtube.app.extractor.Delivery { <fields>; <init>(...); }
-keep class com.testtube.app.extractor.DeliveryCatalog { <fields>; <init>(...); }
-keep class com.testtube.app.extractor.FeedClient$CachedChannel { <fields>; <init>(...); <methods>; }
-keep class com.testtube.app.extractor.FeedClient$RssVideo { <fields>; <init>(...); <methods>; }
-keep class com.testtube.app.extractor.FeedItem { <fields>; <init>(...); <methods>; }
-keep enum com.testtube.app.extractor.FeedItem$Kind { *; }
-keep class com.testtube.app.extractor.LocalSubscriptions$Channel { <fields>; <init>(...); <methods>; }
-keep class com.testtube.app.extractor.PlaybackDetails { <fields>; <init>(...); <methods>; }
-keep enum com.testtube.app.extractor.PlaybackMode { *; }
-keep class com.testtube.app.extractor.PlaybackPlan { <fields>; <init>(...); }
-keep class com.testtube.app.extractor.RelatedVideo { <fields>; <init>(...); <methods>; }
-keep class com.testtube.app.extractor.StreamCandidate { <fields>; <init>(...); }
-keep enum com.testtube.app.extractor.StreamCandidateKind { *; }
-keep class com.testtube.app.extractor.StreamCatalog { <fields>; <init>(...); }
-keep class com.testtube.app.extractor.VideoDetails { <fields>; <init>(...); }
-keep class com.testtube.app.filter.BlockedChannel { <fields>; <init>(...); <methods>; }
-keep class com.testtube.app.history.WatchHistory$Entry { <fields>; <init>(...); <methods>; }
-keep class com.testtube.app.player.common.PlayerPreferences$Played { <fields>; <init>(...); }
-keep class com.testtube.app.player.common.PlayerPreferences$Progress { <fields>; <init>(...); }
-keep class com.testtube.app.playlist.LocalPlaylists$Entry { <fields>; <init>(...); }
-keep class com.testtube.app.playlist.LocalPlaylists$Playlist { <fields>; <init>(...); }
-keep class com.testtube.app.player.queue.QueueItem { <fields>; <init>(...); }

# NewPipe stream models inside PlaybackDetails (cached and deep-copied with Gson)
-keep enum org.schabi.newpipe.extractor.MediaFormat { *; }
-keep class org.schabi.newpipe.extractor.services.youtube.ItagItem { <fields>; <init>(...); }
-keep enum org.schabi.newpipe.extractor.services.youtube.ItagItem$ItagType { *; }
-keep class org.schabi.newpipe.extractor.stream.AudioStream { <fields>; <init>(...); }
-keep enum org.schabi.newpipe.extractor.stream.AudioTrackType { *; }
-keep enum org.schabi.newpipe.extractor.stream.DeliveryMethod { *; }
-keep class org.schabi.newpipe.extractor.stream.Stream { <fields>; <init>(...); }
-keep class org.schabi.newpipe.extractor.stream.StreamSegment { <fields>; <init>(...); }
-keep enum org.schabi.newpipe.extractor.stream.StreamType { *; }
-keep class org.schabi.newpipe.extractor.stream.SubtitlesStream { <fields>; <init>(...); }
-keep class org.schabi.newpipe.extractor.stream.VideoStream { <fields>; <init>(...); }

# the PoToken page calls back through these
-keepclassmembers class com.testtube.app.extractor.potoken.PoTokenBridge {
    @android.webkit.JavascriptInterface <methods>;
}

# Rhino looks itself up by name a lot. It always runs interpreted, so the compiler (JVM bytecode,
# useless on Android anyway) can go.
-keep class !org.mozilla.javascript.optimizer.**,org.mozilla.javascript.** { *; }

# protobuf lite finds fields by name
-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }

# isoparser creates its box classes by reflection
-keep class com.googlecode.mp4parser.** { *; }
-keep class com.coremedia.iso.** { *; }
-keep class com.mp4parser.** { *; }

# optional deps never used on Android
-dontwarn com.google.common.collect.**
-dontwarn com.google.protobuf.**
-dontwarn com.google.re2j.**
-dontwarn com.grack.nanojson.**
-dontwarn java.awt.**
-dontwarn java.beans.**
-dontwarn javax.annotation.**
-dontwarn javax.imageio.**
-dontwarn javax.money.**
-dontwarn javax.script.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.javamoney.moneta.**
-dontwarn org.joda.time.**
-dontwarn org.jsoup.**
-dontwarn org.jspecify.annotations.**
-dontwarn org.mozilla.classfile.**
-dontwarn org.mozilla.javascript.**
-dontwarn springfox.documentation.**

# Rust core: the JNI functions are looked up by class and method name
-keep class org.schabi.newpipe.extractor.utils.NativeJavaScript {
    native <methods>;
}
-keep class org.schabi.newpipe.extractor.utils.NativeRegex {
    native <methods>;
}

# Release builds drop debug and info logging. Warnings and errors stay
# for crash reports. The extractor's logger is never set, so its debug calls do nothing anyway.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
-assumenosideeffects class org.schabi.newpipe.extractor.utils.ExtractorLogger {
    public static void d(...);
}
