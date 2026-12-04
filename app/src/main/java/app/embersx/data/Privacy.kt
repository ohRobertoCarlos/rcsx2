package app.embersx.data

import android.content.Context
import app.embersx.BuildConfig
import java.util.UUID

/**
 * Consentimento (LGPD): aceite dos Termos de Uso e da Política de Privacidade (obrigatório para usar o
 * app) e a escolha, separada e desligada por padrão, de compartilhar dados de uso e erros.
 */
class PrivacyStore(context: Context) {
    private val sp = context.getSharedPreferences("privacy", Context.MODE_PRIVATE)

    /**
     * Pede o aceite quando os textos mudam: nova TERMS_VERSION ou a telemetria ligada no build
     * (a Política passa a descrever a coleta) depois de um aceite sem ela.
     */
    val needsAcceptance: Boolean
        get() = sp.getInt("terms_version", 0) < TERMS_VERSION ||
            (BuildConfig.TELEMETRY_ENABLED && !sp.getBoolean("terms_telemetry", false))

    fun accept(shareData: Boolean) {
        sp.edit()
            .putInt("terms_version", TERMS_VERSION)
            .putBoolean("terms_telemetry", BuildConfig.TELEMETRY_ENABLED)
            .putLong("accepted_at", System.currentTimeMillis())
            .apply()
        shareUsageData = shareData
    }

    val acceptedAt: Long get() = sp.getLong("accepted_at", 0)

    /** Compartilhar dados de uso, desempenho e erros. Desligado por padrão (opt-in). */
    var shareUsageData: Boolean
        get() = BuildConfig.TELEMETRY_ENABLED && sp.getBoolean("share_data", false)
        set(v) = sp.edit().putBoolean("share_data", v).putLong("share_changed_at", System.currentTimeMillis()).apply()

    /** ID aleatório desta instalação (não é o ID do aparelho); pode ser trocado a qualquer momento. */
    val installId: String
        get() = sp.getString("install_id", null) ?: newInstallId()

    fun newInstallId(): String = UUID.randomUUID().toString().also { sp.edit().putString("install_id", it).apply() }

    companion object {
        const val TERMS_VERSION = 1
    }
}
