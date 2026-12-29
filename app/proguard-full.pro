# The full edition only: Miroir Light has no remote control.
# Started by name from outside the app, over wireless debugging
-keep class com.miroir.control.ControlHelper { public static void main(java.lang.String[]); }
# Plugins are built against the core as it is: its names, and the companions D8 moves default methods to
-keep class com.miroir.core.** { *; }
-keep interface com.miroir.core.** { *; }
