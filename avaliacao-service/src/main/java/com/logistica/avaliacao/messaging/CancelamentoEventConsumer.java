package com.logistica.avaliacao.messaging;

import com.logistica.avaliacao.domain.ColetaId;
import com.logistica.avaliacao.service.AvaliacaoCompensacaoService;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.kafka.receiver.KafkaReceiver;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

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

    public CancelamentoEventConsumer(KafkaReceiver<String, String> kafkaReceiver, AvaliacaoCompensacaoService compensacaoService, ObjectMapper objectMapper, ObjectMapper objectMapper1) {
        this.kafkaReceiver = kafkaReceiver;
        this.compensacaoService = compensacaoService;
        this.objectMapper = objectMapper1;
    }

    @PostConstruct
    public void iniciarConsumo(){
        kafkaReceiver.receive().concatMap(record -> processar(record.value())
                .doOnSuccess(v -> record.receiverOffset().acknowledge())
                .onErrorResume(erro -> {
                    log.error("Falha ao processar evento de cancelamento , offset não avançado " , erro);
                    return Mono.empty();
                    }))
                .subscribe();
        log.info("Consumidor de eventos de cancelamento iniciado");
    }


    private Mono<Void> processar(String payloadJson){
        return Mono.fromCallable(() -> objectMapper.readValue(payloadJson, CancelamentoEventPayload.class))
                .onErrorMap(erro -> new EventoInvalidoException("Payload inválido: " + payloadJson , erro))
                .flatMap(payload -> {
                    ColetaId coletaId = ColetaId.de(payload.coletaId());
                    log.info("Evento de cancelamento recebido para a coleta  {} ", coletaId);
                    return compensacaoService.compensar(coletaId);
                });
    }


}
