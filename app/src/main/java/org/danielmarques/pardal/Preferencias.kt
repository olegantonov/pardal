package org.danielmarques.pardal

import android.content.Context

/** Configuração persistida. Poucas opções, todas com padrão utilizável. */
class Preferencias(contexto: Context) {

    private val prefs = contexto.getSharedPreferences("pardal", Context.MODE_PRIVATE)

    var iniciarNoBoot: Boolean
        get() = prefs.getBoolean("iniciar_no_boot", true)
        set(v) = prefs.edit().putBoolean("iniciar_no_boot", v).apply()

    var volume: Float
        get() = prefs.getFloat("volume", 1.0f)
        set(v) = prefs.edit().putFloat("volume", v.coerceIn(0f, 1f)).apply()

    var toleranciaExcessoKmh: Int
        get() = prefs.getInt("tolerancia_excesso", 7)
        set(v) = prefs.edit().putInt("tolerancia_excesso", v.coerceIn(0, 30)).apply()

    var ignorarAfericaoVencida: Boolean
        get() = prefs.getBoolean("ignorar_afericao_vencida", false)
        set(v) = prefs.edit().putBoolean("ignorar_afericao_vencida", v).apply()

    var atualizarAutomaticamente: Boolean
        get() = prefs.getBoolean("atualizar_auto", true)
        set(v) = prefs.edit().putBoolean("atualizar_auto", v).apply()

    /** Versão do banco atualmente em disco, para comparar com o manifesto. */
    var versaoBanco: String
        get() = prefs.getString("versao_banco", "") ?: ""
        set(v) = prefs.edit().putString("versao_banco", v).apply()

    var ultimaChecagemMs: Long
        get() = prefs.getLong("ultima_checagem", 0L)
        set(v) = prefs.edit().putLong("ultima_checagem", v).apply()
}
