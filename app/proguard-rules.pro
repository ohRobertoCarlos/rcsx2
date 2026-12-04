# Métodos nativos são resolvidos por nome: Java_app_embersx_NativeBridge_* (núcleo demo) e
# Java_app_embersx_core_Ps2Core_* (PCSX2). A regra abaixo mantém classes e nomes dos métodos native.
-keep class app.embersx.NativeBridge { *; }
-keepclasseswithmembernames class * { native <methods>; }
