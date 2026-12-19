# The saved library is written by SnapshotCodec field by field (no Java serialization or
# reflection), so the data layer no longer needs to be kept whole: R8 may now optimise it.
# Class names are kept (not members) so crash/freeze reports in Diagnostics stay readable.
-keep,allowshrinking,allowoptimization class com.bscott.glasstv.** { }
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}
-keepattributes SourceFile,LineNumberTable
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
