# Libraries that look up their own classes by name.
-keep class com.jcraft.jsch.** { *; }
-keep class org.bouncycastle.jcajce.provider.** { *; }
-keep class org.bouncycastle.jce.provider.** { *; }
-keep class org.apache.commons.net.ftp.parser.** { *; }
# The Windows shares talk to themselves through methods found by their annotations.
-keep class net.engio.mbassy.** { *; }
-keep class com.hierynomus.** { *; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Parts of these libraries that Android does not have, and that Explorer does not use.
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**
-dontwarn javax.naming.**
-dontwarn javax.security.auth.login.**
-dontwarn sun.security.x509.X509Key
-dontwarn org.objectweb.asm.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn org.newsclub.net.unix.**
-dontwarn com.sun.jna.**
-dontwarn org.apache.logging.log4j.**
-dontwarn java.rmi.UnmarshalException
