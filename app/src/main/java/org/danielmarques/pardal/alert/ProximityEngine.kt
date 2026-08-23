package org.danielmarques.pardal.alert

import org.danielmarques.pardal.data.Radar
import kotlin.math.abs

/** Nível de urgência do aviso, do mais distante ao mais próximo. */
enum class Nivel { AVISO, ATENCAO, IMINENTE }

/** Um aviso a ser tocado. */
data class Alerta(
    val radar: Radar,
    val nivel: Nivel,
    val distanciaM: Double,
    /** Motorista acima do limite do radar mais a tolerância. */
    val acimaDoLimite: Boolean,
)

/** Uma posição do GPS já convertida para o que o motor precisa. */
data class Fixo(
    val lat: Double,
    val lon: Double,
    /** Rumo em graus 0..360. */
    val rumo: Double,
    /** Velocidade em m/s. */
    val velocidade: Double,
    /** Relógio monotônico em milissegundos. */
    val instanteMs: Long,
    /** Se o rumo veio do fixo atual com precisão suficiente para filtrar. */
    val rumoConfiavel: Boolean = true,
)

data class Config(
    /** Abaixo disso o carro está parado ou manobrando: não alerta. */
    val velocidadeMinimaMs: Double = 15 / 3.6,
    /** Segundos até o radar que disparam cada nível. */
    val segundosAviso: Double = 20.0,
    val segundosAtencao: Double = 10.0,
    val segundosIminente: Double = 4.0,
    /** Piso em metros, para não alertar tarde demais em baixa velocidade. */
    val metrosAviso: Double = 300.0,
    val metrosAtencao: Double = 150.0,
    val metrosIminente: Double = 60.0,
    /** Meia largura do corredor na posição do carro. */
    val margemCorredorM: Double = 25.0,
    /** Abertura lateral do corredor por metro percorrido à frente. */
    val aberturaCorredor: Double = 0.06,
    /** Coerência entre o rumo do carro e o eixo, sem distinguir a mão. */
    val toleranciaEixoGraus: Double = 45.0,
    /** Coerência exigida entre o rumo do carro e o sentido fiscalizado. */
    val toleranciaSentidoGraus: Double = 60.0,
    /** Margem sobre o limite antes de considerar excesso, em km/h. */
    val toleranciaExcessoKmh: Int = 7,
    /** Depois disso um radar já avisado volta a poder avisar. */
    val reincidenciaMs: Long = 5 * 60 * 1000L,
    /**
     * Quanto o carro precisa se afastar do ponto de maior aproximação para o
     * radar ser esquecido. Cerca de dois segundos de estrada a 100 km/h — longe
     * demais para ser ruído de GPS, perto o bastante para um retorno ou uma
     * rotatória voltarem a avisar.
     */
    val afastamentoParaEsquecerM: Double = 60.0,
    /** Ignora radar com aferição vencida. Desligado por padrão: a base pode
     *  estar atrasada, e deixar de avisar é pior que avisar demais. */
    val ignorarAfericaoVencida: Boolean = false,
)

/**
 * Decide o que avisar a cada posição do GPS.
 *
 * Por que os limiares são em tempo e não em distância: 500 m a 100 km/h são 18
 * segundos, e a 40 km/h são 45 segundos. Um alerta fixo em metros ou chega
 * tarde na estrada ou vira ruído na cidade. Os pisos em metros existem para o
 * caso oposto, de velocidade tão baixa que o tempo daria poucos metros.
 *
 * A classe guarda estado (que radar já avisou em que nível) e não é thread-safe;
 * o serviço a usa sempre da mesma thread.
 */
class ProximityEngine(
    private val config: Config = Config(),
    /** Injetável para os testes não dependerem do relógio real. */
    private val hojeIso: () -> String = { "" },
) {

    private data class Estado(
        var ultimoNivel: Nivel?,
        var instanteMs: Long,
        /** Menor distância já observada nesta aproximação. */
        var menorDistanciaM: Double,
        val lat: Double,
        val lon: Double,
    )

    private val historico = HashMap<String, Estado>()

    /** Esquece tudo. Usado ao trocar de banco ou reiniciar o serviço. */
    fun reiniciar() = historico.clear()

    /**
     * @param candidatos radares já pré-filtrados por proximidade grosseira
     *   (o [org.danielmarques.pardal.data.GridIndex] cuida disso).
     * @return os avisos que devem tocar agora, do mais urgente ao menos.
     */
    fun avaliar(fixo: Fixo, candidatos: List<Radar>): List<Alerta> {
        limpaHistorico(fixo)

        if (fixo.velocidade < config.velocidadeMinimaMs) return emptyList()

        val alcanceM = maxOf(
            config.metrosAviso,
            fixo.velocidade * config.segundosAviso,
        )
        val hoje = hojeIso()
        val resultado = mutableListOf<Alerta>()

        for (radar in candidatos) {
            if (config.ignorarAfericaoVencida && hoje.isNotEmpty() &&
                radar.afericaoVencida(hoje)
            ) continue

            val distancia = Geo.distancia(fixo.lat, fixo.lon, radar.lat, radar.lon)
            if (distancia > alcanceM) continue

            if (!estaAFrente(fixo, radar, distancia)) continue
            if (!sentidoCoerente(fixo, radar)) continue

            val nivel = nivelPara(distancia, fixo.velocidade) ?: continue
            if (!deveAvisar(radar, nivel, distancia, fixo.instanteMs)) continue

            resultado += Alerta(
                radar = radar,
                nivel = nivel,
                distanciaM = distancia,
                acimaDoLimite = excedeu(fixo.velocidade, radar),
            )
        }

        return resultado.sortedBy { it.distanciaM }
    }

    /**
     * O radar precisa estar dentro de um corredor à frente.
     *
     * A margem em metros barra marginal e via paralela sem ficar mais frouxa
     * conforme o radar se afasta, como acontecia com o cone angular. Numa
     * curva, a tangente pode adiar o primeiro aviso; dentro do raio iminente
     * aceita qualquer geometria para o aviso final nunca sumir.
     */
    private fun estaAFrente(fixo: Fixo, radar: Radar, distancia: Double): Boolean {
        if (distancia <= config.metrosIminente) return true
        if (!fixo.rumoConfiavel) return true

        val projecao = Geo.projeta(fixo.lat, fixo.lon, fixo.rumo, radar.lat, radar.lon)
        if (projecao.avancoM <= 0.0) return false
        val meiaLarguraM = config.margemCorredorM +
            config.aberturaCorredor * projecao.avancoM
        if (abs(projecao.desvioM) > meiaLarguraM) return false

        if (radar.temEixo) {
            val paraleloAoEixo = minOf(
                Geo.diferencaAngular(fixo.rumo, radar.eixo.toDouble()),
                Geo.diferencaAngular(fixo.rumo, radar.eixo + 180.0),
            )
            if (paraleloAoEixo > config.toleranciaEixoGraus) return false
        }
        return true
    }

    /** Se o radar declara o sentido que fiscaliza, o carro tem que ir junto. */
    private fun sentidoCoerente(fixo: Fixo, radar: Radar): Boolean {
        if (!fixo.rumoConfiavel || !radar.temSentido) return true
        return Geo.diferencaAngular(fixo.rumo, radar.sentido.toDouble()) <=
            config.toleranciaSentidoGraus
    }

    private fun nivelPara(distanciaM: Double, velocidadeMs: Double): Nivel? {
        val iminente = maxOf(config.metrosIminente, velocidadeMs * config.segundosIminente)
        val atencao = maxOf(config.metrosAtencao, velocidadeMs * config.segundosAtencao)
        val aviso = maxOf(config.metrosAviso, velocidadeMs * config.segundosAviso)
        return when {
            distanciaM <= iminente -> Nivel.IMINENTE
            distanciaM <= atencao -> Nivel.ATENCAO
            distanciaM <= aviso -> Nivel.AVISO
            else -> null
        }
    }

    private fun excedeu(velocidadeMs: Double, radar: Radar): Boolean {
        if (!radar.temLimite) return false
        val kmh = velocidadeMs * 3.6
        return kmh > radar.limite + config.toleranciaExcessoKmh
    }

    /** Cada radar avisa uma vez por nível, e só progredindo para mais urgente. */
    private fun deveAvisar(radar: Radar, nivel: Nivel, distanciaM: Double, agoraMs: Long): Boolean {
        val estado = historico[radar.id]
        if (estado == null) {
            historico[radar.id] = Estado(nivel, agoraMs, distanciaM, radar.lat, radar.lon)
            return true
        }
        estado.menorDistanciaM = minOf(estado.menorDistanciaM, distanciaM)
        val anterior = estado.ultimoNivel
        if (anterior != null && nivel.ordinal <= anterior.ordinal) return false
        estado.ultimoNivel = nivel
        estado.instanteMs = agoraMs
        return true
    }

    /**
     * Esquece radares já resolvidos.
     *
     * Tem que rodar sobre o histórico inteiro, e não só sobre os candidatos do
     * alcance atual: ao se afastar, o radar sai do alcance antes de qualquer
     * checagem baseada nos candidatos, e o registro ficaria preso até o timeout.
     * Na prática isso silenciava a segunda passagem num retorno ou rotatória.
     */
    private fun limpaHistorico(fixo: Fixo) {
        if (historico.isEmpty()) return
        historico.entries.removeAll { (_, estado) ->
            if (fixo.instanteMs - estado.instanteMs > config.reincidenciaMs) return@removeAll true
            val distancia = Geo.distancia(fixo.lat, fixo.lon, estado.lat, estado.lon)
            distancia > estado.menorDistanciaM + config.afastamentoParaEsquecerM
        }
    }
}
