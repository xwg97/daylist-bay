# DayList Bay v2 R8 / ProGuard rules (keeps Room, Glance, WorkManager, OkHttp, ZXing, receivers)

# Room entities, DAOs, database & data models
-keep class com.daylist.bay.data.** { *; }
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# Manifest components, Glance widgets, alarms, and background workers
-keep class com.daylist.bay.DayListApp { *; }
-keep class com.daylist.bay.MainActivity { *; }
-keep class com.daylist.bay.ClipboardTileService { *; }
-keep class com.daylist.bay.widget.** { *; }
-keep class com.daylist.bay.reminder.** { *; }
-keep class com.daylist.bay.sync.** { *; }
-keep class * extends androidx.glance.appwidget.action.ActionCallback { *; }
-keep class * extends androidx.work.CoroutineWorker { *; }

# ZXing QR scanner (JourneyApps embedded)
-keep class com.daylist.bay.PortraitCaptureActivity { *; }
-keep class com.journeyapps.barcodescanner.** { *; }
-keep class com.google.zxing.** { *; }

# OkHttp / Okio optional JVM/Conscrypt/BouncyCastle checks
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn java.lang.invoke.StringConcatFactory
