# Room calls this constructor reflectively when WorkManager initializes at startup.
-keep class androidx.work.impl.WorkDatabase_Impl {
    public <init>();
}
