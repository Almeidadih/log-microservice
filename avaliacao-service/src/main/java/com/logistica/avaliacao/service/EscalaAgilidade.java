package com.logistica.avaliacao.service;

import java.time.Duration;
import java.time.OffsetDateTime;

/**
 * Escala simples de pontualidade -> nota de 1 a 5, usada pelo
 * EntregaProcessamentoListener para calcular a nota de agilidade
 * automaticamente a partir do tempo entre coleta e entrega.
 *
 * É uma simplificação deliberada (documentada também no Javadoc de
 * Avaliacao.registrarAutomatica): o ideal seria ter um SLA configurável por
 * transportadora ou por tipo de frete, não um limiar fixo igual para todo
 * mundo — fica como próximo passo.
 */
public final class EscalaAgilidade {

    private EscalaAgilidade() {

    }

    public static int calcularNota(OffsetDateTime coletadaEm, OffsetDateTime entregueEm) {
        long horas = Duration.between(coletadaEm, entregueEm).toHours();
        if (horas <= 2) return 5;
        if (horas <= 6) return 4;
        if (horas <= 12) return 3;
        if (horas <= 24) return 2;
        return 1;
    }
}
