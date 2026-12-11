# JEBML uses reflection
-keepclassmembers class * extends org.ebml.Element {
    <init>(...);
}

# Verbose/debug/info logging is silent in a release build (no writer is bound
# outside debug), so the calls and their string literals are dead weight in the
# dex. Warnings and errors stay: they are what a user report is built from.
-assumenosideeffects class voice.core.logging.api.Logger {
    public void v(...);
    public void d(...);
    public void i(...);
}
