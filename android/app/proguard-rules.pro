# Only the libraries' unused code goes (JavaSteam and what it brings: 35 MB of dex). Nothing is renamed or rewritten:
# stack traces stay readable, the native code finds our classes by name.
-dontobfuscate
-dontoptimize
-keepattributes *
-keep class com.factorynative.** { *; }
-keep class org.libsdl.** { *; }
# protobuf's messages: their fields and methods are found by name
-keepclassmembers class * extends com.google.protobuf.GeneratedMessage { *; }
-keepclassmembers class * extends com.google.protobuf.GeneratedMessage$Builder { *; }
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageV3 { *; }
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageV3$Builder { *; }
-keepclassmembers enum * { *; }
# JavaSteam makes its messages and services by class
-keep class in.dragonbra.javasteam.rpc.** { *; }
-keep class in.dragonbra.javasteam.base.** { *; }
-keepclassmembers class in.dragonbra.javasteam.generated.** { *; }
-keepclassmembers class in.dragonbra.javasteam.steam.** { <init>(...); }
-keep class com.github.luben.zstd.** { *; }
# Bouncy Castle finds its ciphers, keys and key stores by name; it stands in for Android's own "BC" (SteamLink), so
# what Android itself asks of that name must be there too (BKS: no TLS without it)
-keep class org.bouncycastle.jce.provider.** { *; }
-keep class org.bouncycastle.jcajce.provider.** { *; }
-dontwarn **
