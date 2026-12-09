package com.logistica.avaliacao.messaging;

import com.logistica.avaliacao.service.AvaliacaoCompensacaoService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.kafka.receiver.KafkaReceiver;
import tools.jackson.databind.ObjectMapper;

/**
 * Consome logistica.cancelamento.eventos e aciona a compensação — é o
 * último elo da cadeia: fiscal-service cancela a nota → logistica-service
 * cancela a coleta e publica aqui → avaliacao-service compensa a avaliação
 * e o ranking, se houver algo a compensar.
 *
 * Mesmo desenho dos outros consumidores do projeto: só confirma o offset
 * depois que a compensação (que já é, ela própria, transacional e
 * idempotente — ver AvaliacaoCompensacaoService) termina com sucesso.
 */
@Component
public class CancelamentoEventConsumer {

    private static final Logger log =  LoggerFactory.getLogger(CancelamentoEventConsumer.class);

    private final KafkaReceiver<String, String> kafkaReceiver;
    private final AvaliacaoCompensacaoService compensacaoService;
    private final ObjectMapper objectMapper;

    public CancelamentoEventConsumer(KafkaReceiver<String, String> kafkaReceiver, AvaliacaoCompensacaoService compensacaoService, ObjectMapper objectMapper) {
        this.kafkaReceiver = kafkaReceiver;
        this.compensacaoService = compensacaoService;
        this.objectMapper = objectMapper;
    }


}
