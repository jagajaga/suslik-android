-keep class me.jagajaga.suslik.core.SusFunctions { *; }
-keep class me.jagajaga.suslik.core.SusFunctions$* { *; }
-keep class me.jagajaga.suslik.core.SusProvider { <init>(); }
# BouncyCastle (circles sealing and recovery): its JCA provider classes name javax.naming and others Android lacks.
-dontwarn org.bouncycastle.**
