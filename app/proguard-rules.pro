# The default Android rules cover the manifest-declared components.
# Started by name from outside the app
-keep class com.miroir.ControlHelper { public static void main(java.lang.String[]); }
# Found by name by the wireless debugging library
-keep class org.conscrypt.OpenSSLProvider { <init>(); }

# Conscrypt's support for Android before 4.4
-dontwarn com.android.org.conscrypt.SSLParametersImpl
-dontwarn org.apache.harmony.xnet.provider.jsse.SSLParametersImpl
