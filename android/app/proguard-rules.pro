# SMBJ uses provider and event-handler classes by name. These rules apply only to minified app builds.
-keep class net.engio.mbassy.listener.** { *; }
-keep class org.bouncycastle.jce.provider.BouncyCastleProvider { *; }
-keep class org.bouncycastle.** { *; }
-dontwarn javax.**
-dontwarn org.slf4j.**
# Kerberos (SPNEGO/GSS) is an optional smbj path; backups sign in with NTLM user/password only.
-dontwarn org.ietf.jgss.**
