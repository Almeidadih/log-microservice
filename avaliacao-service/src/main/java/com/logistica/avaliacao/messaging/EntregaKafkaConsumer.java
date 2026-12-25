package com.logistica.avaliacao.messaging;

import com.logistica.avaliacao.config.RabbitMqConfig;
import jakarta.annotation.PostConstruct;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.kafka.receiver.KafkaReceiver;

import java.util.logging.Logger;

import static org.springframework.amqp.utils.MonoHandler.subscribe;


/**
 * Consome o tópico logistica.entrega.eventos e repassa cada mensagem, sem
 * transformação, para a fila RabbitMQ de processamento. Mesmo espírito do
 * KafkaToRedisBridge do dashboard-gateway: este consumidor Kafka não faz
 * nenhuma lógica de negócio, só entrega a mensagem para outro mecanismo de
 * mensageria — quem processa de verdade é o EntregaProcessamentoListener,
 * do lado do RabbitMQ.
 *
 * Por que não processar direto aqui, no consumidor Kafka? Porque a lógica
 * de retry com atraso (republicar na fila de retry e esperar o TTL) é uma
 * característica do RabbitMQ, não do Kafka — plugar essa mensagem no
 * RabbitMQ desde já é o que habilita usar esse mecanismo.
 */
@Component
public class EntregaKafkaConsumer {

    private static  final Logger log =  Logger.getLogger(EntregaKafkaConsumer.class.getName());

    private final KafkaReceiver<String , String> kafkaReceiver;
    private final RabbitTemplate rabbitTemplate;

    public EntregaKafkaConsumer(KafkaReceiver<String, String> kafkaReceiver, RabbitTemplate rabbitTemplate) {
        this.kafkaReceiver = kafkaReceiver;
        this.rabbitTemplate = rabbitTemplate;
    }

    @PostConstruct
    public void iniciarConsumo() {
        kafkaReceiver.receive()
                .concatMap(record -> Mono.fromRunnable(() ->
                                rabbitTemplate.convertAndSend(RabbitMqConfig.FILA_PROCESSAMENTO, record.value()))
                        .doOnSuccess(v -> record.receiverOffset().acknowledge())
                        .onErrorResume(erro -> {
                            log.error("Falha ao repassar evento de entrega para o RabbitMQ", erro);
                            return Mono.empty();
                        }))
                .subscribe();

        log.info("Ponte Kafka -> RabbitMQ (entrega) iniciada");
    }
}
