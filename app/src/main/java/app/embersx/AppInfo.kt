package app.embersx

/**
 * Identidade visível do app. O nome vem de gradle.properties (app.name): é o único lugar a mudar
 * para renomear. Os nomes internos (pacote app.embersx, classes Ember*) não aparecem ao usuário.
 */
object AppInfo {
    val name: String get() = BuildConfig.APP_NAME
    val version: String get() = BuildConfig.VERSION_NAME

    /** Código-fonte (GPLv3), de gradle.properties (app.sourceUrl); vazio = não mostrar. */
    val sourceUrl: String get() = BuildConfig.SOURCE_URL
}
