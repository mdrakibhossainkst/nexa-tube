# NexaTube uses org.json (platform) and no reflection-based serialization.
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-keep class com.nexa.tube.player.PlaybackService { *; }
-keep class com.nexa.tube.download.DownloadService { *; }

# jump3r: its javax.sound wrapper (LameEncoder) is unused on Android.
-dontwarn javax.sound.**
-dontwarn de.sciss.jump3r.lowlevel.**
