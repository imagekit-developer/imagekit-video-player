# ExoPlayer2Bridge reads these by reflection: VERSION so it reports the app's ExoPlayer version rather than
# the one we compile against, and getSurfaceSize() because it only exists from 2.18.
-keep class com.google.android.exoplayer2.ExoPlayerLibraryInfo {
    public static final java.lang.String VERSION;
}
-keepclassmembers class * implements com.google.android.exoplayer2.Player {
    public com.google.android.exoplayer2.util.Size getSurfaceSize();
}
-keepclassmembers class com.google.android.exoplayer2.util.Size {
    public int getWidth();
    public int getHeight();
}
