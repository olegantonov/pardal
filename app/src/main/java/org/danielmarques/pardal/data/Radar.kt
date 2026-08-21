package org.danielmarques.pardal.data

/** Um radar do banco. Espelha uma linha de `radares.csv.gz`. */
data class Radar(
    val id: String,
    val lat: Double,
    val lon: Double,
    /** Velocidade fiscalizada em km/h, ou [LIMITE_DESCONHECIDO]. */
    val limite: Int = LIMITE_DESCONHECIDO,
    /** Rumo do fluxo fiscalizado em graus (0 = norte), ou [SENTIDO_DESCONHECIDO]. */
    val sentido: Int = SENTIDO_DESCONHECIDO,
    val tipo: String = "fixo",
    val fonte: String = "",
    /** Validade da aferição do INMETRO em ISO-8601, ou vazio se desconhecida. */
    val validade: String = "",
) {
    val temLimite: Boolean get() = limite != LIMITE_DESCONHECIDO
    val temSentido: Boolean get() = sentido != SENTIDO_DESCONHECIDO

    /**
     * Aferição vencida na data informada. Radar sem data conhecida não conta
     * como vencido — a ausência de dado não é prova de irregularidade.
     */
    fun afericaoVencida(hojeIso: String): Boolean =
        validade.isNotEmpty() && validade < hojeIso

    companion object {
        const val LIMITE_DESCONHECIDO = 0
        const val SENTIDO_DESCONHECIDO = -1
    }
}
