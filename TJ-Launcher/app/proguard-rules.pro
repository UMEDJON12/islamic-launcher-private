# Room derives the generated implementation name from the database class.
-keep,allowoptimization class com.tjlauncher.app.core.Database
-keep,allowoptimization class com.tjlauncher.app.core.Database_Impl { public <init>(); }
-keep,allowoptimization class com.tjlauncher.app.core.Section { *; }
# Preferences DataStore ships consumer rules. Retain the protobuf message fields
# read by its embedded runtime, including versions using the shaded package.
-keepclassmembers class * extends androidx.datastore.preferences.protobuf.GeneratedMessageLite { <fields>; }

# The library uses reflection and native object layouts.
-keep class org.lsposed.hiddenapibypass.** { *; }

# Stable component names are also used by Android grants, pinned tiles and jobs.
-keep,allowoptimization class com.tjlauncher.app.launcher.HomeActivity { public <init>(); }
-keep,allowoptimization class com.tjlauncher.app.launcher.AssistActivity { public <init>(); }
-keep,allowoptimization class com.tjlauncher.app.launcher.PinItemActivity { public <init>(); }
-keep,allowoptimization class com.tjlauncher.app.launcher.InstallShortcutReceiver { public <init>(); }
-keep,allowoptimization class com.tjlauncher.app.launcher.LauncherNotifications { public <init>(); }
-keep,allowoptimization class com.tjlauncher.app.launcher.LauncherAccessibility { public <init>(); }
-keep,allowoptimization class com.tjlauncher.app.launcher.LockAdmin { public <init>(); }
-keep,allowoptimization class com.tjlauncher.app.launcher.ScreenSearchTile { public <init>(); }
-keep,allowoptimization class com.tjlauncher.app.updates.UpdatesActivity { public <init>(); }
-keep,allowoptimization class com.tjlauncher.app.updates.UpdateDownloadService { public <init>(); }
-keep,allowoptimization class com.tjlauncher.app.updates.UpdateManager { *; }
-keep,allowoptimization class com.tjlauncher.app.updates.UpdateManager$InstallResult { public <init>(); }
-keep,allowoptimization class com.tjlauncher.app.updates.UpdateManager$UpdateJob { public <init>(); }
-keep,allowoptimization class * extends android.appwidget.AppWidgetHost { public <init>(...); }
-keep,allowoptimization class * extends android.appwidget.AppWidgetHostView { public <init>(...); }

# Store profiles use explicit JSONObject keys. Preserve the profile entry points.
-keepclassmembers,allowoptimization class com.tjlauncher.app.core.Store {
    public org.json.JSONObject backup(...);
    public void validate(...);
    public void restore(...);
    public org.json.JSONObject layoutSnapshot(...);
    public void applyLayout(...);
}
