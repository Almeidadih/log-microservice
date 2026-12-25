package com.logistica.avaliacao.messaging;

import com.logistica.avaliacao.domain.ColetaId;
import com.logistica.avaliacao.service.ColetaProjecaoService;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.kafka.receiver.KafkaReceiver;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.util.UUID;


/**
 * Consome o tópico logistica.coleta.eventos e mantém a projeção local de
 * coletas atualizada — mesmo desenho do NotaFiscalEventConsumer no
 * logistica-service: parse -> upsert -> só então confirma o offset.
 */
@Component
public class ColetaEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(ColetaEventConsumer.class);

    private final KafkaReceiver<String , String> kafkaReceiver;
    private final ColetaProjecaoService projecaoService;
    private final ObjectMapper objectMapper;


    public ColetaEventConsumer(KafkaReceiver<String, String> kafkaReceiver, ColetaProjecaoService projecaoService, ObjectMapper objectMapper) {
        this.kafkaReceiver = kafkaReceiver;
        this.projecaoService = projecaoService;
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    public void  iniciarConsumo(){
        kafkaReceiver.receive()
                .concatMap(record -> processar(record.value())
                        .doOnSuccess(v -> record.receiverOffset().acknowledge())
                        .onErrorResume(erro -> {
                            log.error("Falha ao processar evento de coleta , offset não avançado " , erro);
                            return Mono.empty();
                        }))
                .subscribe();
    }

    private Mono<Void> processar(String payloadJson) {
        return Mono.fromCallable(() -> objectMapper.readValue(payloadJson, ColetaEventPayload.class))
                .onErrorMap(erro -> new EventoInvalidoException("Payload inválido: " + payloadJson, erro))
                .flatMap(payload -> {
                    ColetaId id = ColetaId.de(payload.coletaId());
                    log.info("Evento de coleta recebido: {} ({}/{})" , id, payload.cidade(), payload.uf());
                    return projecaoService.upsert(id, UUID.fromString(payload.transportadoraId()),
                            payload.cidade(),payload.uf(), OffsetDateTime.parse(payload.coletadaEm()));
                });
    }
}
