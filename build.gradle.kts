plugins {
    // AGP 9 traz o Kotlin embutido (KGP 2.2.10); o plugin do Compose precisa da mesma versão.
    id("com.android.application") version "9.4.1" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10" apply false
}
