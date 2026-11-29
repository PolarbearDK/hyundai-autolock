# WorkManager 2.10 stores its jobs in a Room database that Room creates by reflection.
# R8 (AGP 9) strips WorkDatabase_Impl's no-arg constructor, and the release build then
# crashes on start with NoSuchMethodException: androidx.work.impl.WorkDatabase_Impl.<init>.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
