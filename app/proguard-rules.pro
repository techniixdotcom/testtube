-keepattributes Signature,EnclosingMethod,InnerClasses,*Annotation*,SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

-keepclassmembernames enum com.testtube.app.** { <fields>; }

-keep class com.testtube.app.downloader.core.history.DownloadRecord { <fields>; <init>(...); }
-keep enum com.testtube.app.downloader.core.history.DownloadStatus { *; }
-keep enum com.testtube.app.downloader.core.history.DownloadType { *; }
-keep class com.testtube.app.extractor.Delivery { <fields>; <init>(...); }
-keep class com.testtube.app.extractor.DeliveryCatalog { <fields>; <init>(...); }
-keep class com.testtube.app.extractor.ChannelFeeds$CachedChannel { <fields>; <init>(...); <methods>; }
-keep class com.testtube.app.extractor.ChannelFeeds$RssVideo { <fields>; <init>(...); <methods>; }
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
-keep class com.testtube.app.filter.ListedChannel { <fields>; <init>(...); <methods>; }
-keep class com.testtube.app.history.WatchHistory$Entry { <fields>; <init>(...); <methods>; }
-keep class com.testtube.app.player.common.PlayerPreferences$Played { <fields>; <init>(...); }
-keep class com.testtube.app.player.common.PlayerPreferences$Progress { <fields>; <init>(...); }
-keep class com.testtube.app.playlist.LocalPlaylists$Entry { <fields>; <init>(...); }
-keep class com.testtube.app.playlist.LocalPlaylists$Playlist { <fields>; <init>(...); }
-keep class com.testtube.app.player.queue.QueueItem { <fields>; <init>(...); }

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

-keepclassmembers class com.testtube.app.extractor.potoken.PoTokenBridge {
    @android.webkit.JavascriptInterface <methods>;
}

-keep class !org.mozilla.javascript.optimizer.**,org.mozilla.javascript.** { *; }

-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }

-keep class com.googlecode.mp4parser.** { *; }
-keep class com.coremedia.iso.** { *; }
-keep class com.mp4parser.** { *; }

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

-keep class org.schabi.newpipe.extractor.utils.NativeJavaScript {
    native <methods>;
}
-keep class org.schabi.newpipe.extractor.utils.NativeRegex {
    native <methods>;
}

-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
-assumenosideeffects class org.schabi.newpipe.extractor.utils.ExtractorLogger {
    public static void d(...);
}
