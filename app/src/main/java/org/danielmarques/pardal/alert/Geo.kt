package org.danielmarques.pardal.alert

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Cálculos geodésicos. Sem dependência de Android, para rodar nos testes JVM. */
object Geo {

    private const val RAIO_TERRA_M = 6371008.8

    data class Projecao(val avancoM: Double, val desvioM: Double)

    /** Distância em metros entre dois pontos. */
    fun distancia(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = p2 - p1
        val dl = Math.toRadians(lon2 - lon1)
        val a = sin(dp / 2) * sin(dp / 2) +
            cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * RAIO_TERRA_M * asin(sqrt(a))
    }

    /** Rumo inicial de (lat1,lon1) para (lat2,lon2), em graus 0..360. */
    fun rumo(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dl = Math.toRadians(lon2 - lon1)
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    /**
     * Projeta o alvo nos eixos longitudinal e lateral definidos pelo rumo.
     *
     * A aproximação equiretangular evita trigonometria geodésica desnecessária
     * e, no alcance subquilométrico dos alertas, o erro é desprezível.
     */
    fun projeta(
        latOrigem: Double,
        lonOrigem: Double,
        rumoGraus: Double,
        latAlvo: Double,
        lonAlvo: Double,
    ): Projecao {
        val lat1 = Math.toRadians(latOrigem)
        val lat2 = Math.toRadians(latAlvo)
        val norteM = (lat2 - lat1) * RAIO_TERRA_M
        val lesteM = Math.toRadians(lonAlvo - lonOrigem) *
            cos((lat1 + lat2) / 2.0) * RAIO_TERRA_M
        val rumo = Math.toRadians(rumoGraus)

        return Projecao(
            avancoM = norteM * cos(rumo) + lesteM * sin(rumo),
            desvioM = lesteM * cos(rumo) - norteM * sin(rumo),
        )
    }

    /**
     * Menor diferença entre dois rumos, em graus 0..180.
     *
     * Precisa tratar a virada do círculo: 350° e 10° estão a 20° de distância,
     * não a 340°.
     */
    fun diferencaAngular(a: Double, b: Double): Double {
        val d = abs((a - b) % 360.0)
        return if (d > 180.0) 360.0 - d else d
    }
}
